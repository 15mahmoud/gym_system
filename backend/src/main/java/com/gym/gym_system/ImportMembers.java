package com.gym.gym_system;

import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;

@Service
class ImportMembers {
    static final List<String> HEADINGS=List.of("name","phone","email","plan","startDate","endDate","price","paid");
    record Row(int line,String name,String phone,String email,String plan,String startDate,String endDate,String price,String paid,List<String> errors){}
    record Record(Row row,GymModels.MemberInput member,String phoneKey,Long planId,LocalDate startDate,LocalDate endDate,BigDecimal price,BigDecimal paid){}
    record Result(int createdMembers,int createdMemberships){}
    record Preview(String token,int expiresInSeconds,int total,int valid,int invalid,List<Row> rows){}
    private final GymStore db;
    private final GymOperations ops;
    private final Validator validator;
    ImportMembers(GymStore db,GymOperations ops,Validator validator){this.db=db;this.ops=ops;this.validator=validator;}

    @Transactional(readOnly=true)
    List<Record> inspect(long gym,List<ImportFile.Line> input) {
        if(input.isEmpty()) throw invalid("The file has no header row.");
        var headings=input.getFirst();
        if(headings.formula()) throw invalid("The header must contain literal column names.");
        Map<String,Integer> indexes=new HashMap<>();
        var allowed=HEADINGS.stream().map(ImportMembers::key).collect(Collectors.toSet());
        for(int i=0;i<headings.cells().size();i++){
            String k=key(headings.cells().get(i));
            if(k.isEmpty()) continue;
            if(!allowed.contains(k)||indexes.putIfAbsent(k,i)!=null) throw invalid("Use the supported, unique column headings in the template.");
        }
        if(!indexes.containsKey("name")||!indexes.containsKey("phone")) throw invalid("The name and phone columns are required.");
        var existing=db.entityManager().createQuery("select phone from Member where gymId=:gym",String.class)
            .setParameter("gym",gym).getResultStream().map(ImportMembers::phoneKey).collect(Collectors.toSet());
        var plans=db.entityManager().createQuery("from Plan where gymId=:gym and active=true",Plan.class)
            .setParameter("gym",gym).getResultStream().collect(Collectors.groupingBy(p->key(p.name)));
        var counts=input.stream().skip(1).map(r->phoneKey(cell(r,indexes,"phone"))).filter(s->!s.isBlank())
            .collect(Collectors.groupingBy(k->k,Collectors.counting()));
        return input.stream().skip(1).map(r->inspectRow(r,indexes,existing,plans,counts)).toList();
    }

    private Record inspectRow(ImportFile.Line line,Map<String,Integer> indexes,Set<String> existing,Map<String,List<Plan>> plans,Map<String,Long> counts) {
        List<String> errors=new ArrayList<>();
        if(line.formula()) errors.add("Formulas and Excel error cells are not allowed.");
        for(int i=0;i<line.cells().size();i++) if(!line.cells().get(i).isBlank() && !indexes.containsValue(i)) {
            errors.add("A value has no supported column heading.");break;
        }
        String name=cell(line,indexes,"name"),phone=cell(line,indexes,"phone"),email=cell(line,indexes,"email"),plan=cell(line,indexes,"plan");
        String start=cell(line,indexes,"startDate"),end=cell(line,indexes,"endDate"),price=cell(line,indexes,"price"),paid=cell(line,indexes,"paid");
        String normalized=MemberPortal.normalizedOrNull(phone), key=phoneKey(phone);
        var member=new GymModels.MemberInput(name,normalized==null?phone:normalized,email,null);
        if(name.matches("^[=+@-].*") || name.codePoints().anyMatch(Character::isISOControl)) errors.add("Use a literal name without control characters.");
        if(key.length()<6||key.length()>16) errors.add("Enter a valid phone number (6–16 digits).");
        validator.validate(member).stream().map(v->v.getPropertyPath().toString()).distinct().sorted()
            .forEach(field->errors.add("Check "+field+"."));
        if(!key.isBlank() && existing.contains(key)) errors.add("Phone already exists in this gym.");
        if(!key.isBlank() && counts.getOrDefault(key,0L)>1L) errors.add("Phone repeats in the file.");
        Long planId=null;LocalDate begins=null,until=null;BigDecimal amount=null,opening=null;
        if(!plan.isBlank() || !start.isBlank() || !end.isBlank() || !price.isBlank() || !paid.isBlank()) {
            var found=plans.getOrDefault(key(plan),List.of());
            if(found.size()!=1) errors.add("Select the exact name of one active existing plan.");
            else planId=found.getFirst().id;
            begins=date(start,"startDate",errors);
            if(!end.isBlank()) until=date(end,"endDate",errors);
            else if(begins!=null && found.size()==1) until=begins.plusDays(found.getFirst().durationDays-1L);
            if(until!=null&&begins!=null&&until.isBefore(begins)) errors.add("endDate cannot precede startDate.");
            amount=price.isEmpty()?(found.size()==1?found.getFirst().price:null):money(price,"price",errors);
            opening=paid.isEmpty()?BigDecimal.ZERO:money(paid,"paid",errors);
            if(amount!=null&&opening!=null&&opening.compareTo(amount)>0) errors.add("Opening paid balance cannot exceed price.");
        }
        var row=new Row(line.row(),name,normalized==null?phone:normalized,email,plan,start,
            end.isBlank()&&until!=null?until.toString():end,price.isBlank()&&amount!=null?amount.toPlainString():price,
            paid.isBlank()&&opening!=null?opening.toPlainString():paid,List.copyOf(errors));
        return new Record(row,member,key,planId,begins,until,amount,opening);
    }

    @Transactional
    Result apply(long gym,List<ImportFile.Line> input,List<Record> prior) {
        db.lockGym(gym);
        var current=inspect(gym,input);
        if(current.isEmpty() || current.stream().anyMatch(r->!r.row().errors().isEmpty()) || !same(prior,current))
            throw ApiProblem.conflict("IMPORT_CHANGED","The file or matching gym records changed. Preview it again.");
        int memberships=0;
        for(Record r:current) {
            var member=ops.createMember(gym,r.member());
            if(r.planId()!=null) {
                var sub=new Membership();
                sub.memberId=member.id();sub.planId=r.planId();sub.startDate=r.startDate();sub.endDate=r.endDate();
                sub.price=r.price();sub.paid=r.paid();
                db.add(sub,gym);
                memberships++;
            }
        }
        return new Result(current.size(),memberships);
    }
    private static boolean same(List<Record>a,List<Record>b){
        if(a.size()!=b.size()) return false;
        for(int i=0;i<a.size();i++){
            Record x=a.get(i),y=b.get(i);
            if(!Objects.equals(x.planId(),y.planId())||!Objects.equals(x.endDate(),y.endDate())||
                (x.price()!=null && x.price().compareTo(y.price())!=0)) return false;
        }
        return true;
    }
    private static String cell(ImportFile.Line r,Map<String,Integer> indexes,String name){
        Integer i=indexes.get(key(name));
        return i==null||i>=r.cells().size()?"":r.cells().get(i).strip();
    }
    private static String key(String value){return value.strip().toLowerCase(Locale.ROOT);}
    private static String phoneKey(String value){
        String normalized=MemberPortal.normalizedOrNull(value);
        var b=new StringBuilder();
        (normalized==null?value:normalized).codePoints().filter(Character::isDigit).forEach(c->b.append(Character.digit(c,10)));
        return b.toString();
    }
    private static LocalDate date(String value,String field,List<String> errors) {
        try{
            var d=LocalDate.parse(value);
            if(d.getYear()>=2000&&d.getYear()<=2200) return d;
        } catch(DateTimeParseException ignored){}
        errors.add("Enter "+field+" as YYYY-MM-DD between 2000 and 2200.");return null;
    }
    private static BigDecimal money(String value,String field,List<String> errors) {
        if(value.matches("[0-9]{1,12}(?:\\.[0-9]{1,2})?")) return new BigDecimal(value);
        errors.add("Enter "+field+" as non-negative EGP with up to two decimal places.");return null;
    }
    static ApiProblem invalid(String message){return new ApiProblem(HttpStatus.BAD_REQUEST,"IMPORT_INVALID",message);}
}
