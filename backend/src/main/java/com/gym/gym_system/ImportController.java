package com.gym.gym_system;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@RestController
@RequestMapping("/api/imports/members")
class ImportController {
    private static final int TTL=300, MAX_PREVIEWS=48;
    private final ImportMembers imports;
    private final Clock clock;
    private final Map<String,Pending> previews = new HashMap<>();
    private record Identity(long gym,long owner,String session,String credential){}
    private record Pending(Identity identity,Instant expires,List<ImportFile.Line> lines,List<ImportMembers.Record> records){}
    private record Confirmation(@NotBlank @Size(max=40) String token){}
    private final Set<String> committing=new HashSet<>();
    private final Semaphore parsing=new Semaphore(2);
    ImportController(ImportMembers imports,Clock clock){this.imports=imports;this.clock=clock;}

    @GetMapping("/template")
    ResponseEntity<byte[]> template(@AuthenticationPrincipal GymPrincipal principal){
        requireOwner(principal);
        String headers=String.join(",",ImportMembers.HEADINGS)+"\r\n";
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"nadiorbit-members.csv\"")
            .contentType(new MediaType("text","csv",StandardCharsets.UTF_8))
            .body(("\uFEFF"+headers).getBytes(StandardCharsets.UTF_8));
    }

    @PostMapping(value="/preview",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ImportMembers.Preview preview(@AuthenticationPrincipal GymPrincipal principal,HttpServletRequest request,
                                  @RequestParam("file") MultipartFile file) {
        var identity=identity(principal,request);
        if(!parsing.tryAcquire()) throw new ApiProblem(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED","Try a little later.");
        List<ImportFile.Line> input;
        List<ImportMembers.Record> records;
        try {
            input=ImportFile.read(file);
            records=imports.inspect(identity.gym(),input);
        } finally { parsing.release(); }
        int total=records.size();
        int valid=(int)records.stream().filter(r->r.row().errors().isEmpty()).count();
        String token=null;
        synchronized(this) {
            purge();
            previews.entrySet().removeIf(e->e.getValue().identity().equals(identity) && !committing.contains(e.getKey()));
            if(total>0 && valid==total) {
                if(previews.size()>=MAX_PREVIEWS) throw new ApiProblem(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED","Try a little later.");
                token=UUID.randomUUID().toString();
                previews.put(token,new Pending(identity,clock.instant().plusSeconds(TTL),input,records));
            }
        }
        return new ImportMembers.Preview(token,token==null?0:TTL,total,valid,total-valid,records.stream().map(ImportMembers.Record::row).toList());
    }

    @PostMapping("/commit")
    ImportMembers.Result commit(@AuthenticationPrincipal GymPrincipal principal,HttpServletRequest request,@Valid @RequestBody Confirmation confirmation){
        var identity=identity(principal,request);
        String token=confirmation.token();
        Pending candidate;
        synchronized(this) {
            purge();
            candidate=previews.get(token);
            if(candidate==null||!candidate.identity().equals(identity))
                throw new ApiProblem(HttpStatus.CONFLICT,"IMPORT_EXPIRED","This preview is unavailable. Create a new preview.");
            if(!committing.add(token)) throw ApiProblem.conflict("IMPORT_CHANGED","This import is already being applied.");
        }
        try {
            var result=imports.apply(identity.gym(),candidate.lines(),candidate.records());
            synchronized(this){previews.remove(token);}
            return result;
        } finally { synchronized(this){committing.remove(token);} }
    }
    @Scheduled(fixedDelay=60_000)
    synchronized void purge(){
        previews.entrySet().removeIf(e->!committing.contains(e.getKey())&&!e.getValue().expires().isAfter(clock.instant()));
    }
    private static Identity identity(GymPrincipal p,HttpServletRequest request){
        requireOwner(p);
        var session=request.getSession(false);
        if(session==null) throw new ApiProblem(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","Please sign in.");
        return new Identity(p.gymId(),p.staffId(),session.getId(),p.credentialVersion());
    }
    private static void requireOwner(GymPrincipal p){
        if(p==null || p.role()!=GymModels.Role.OWNER) throw new ApiProblem(HttpStatus.FORBIDDEN,"FORBIDDEN","Only a gym owner can import member data.");
    }
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<GymModels.ErrorBody> tooBig(){
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(new GymModels.ErrorBody("File must be no larger than 512 KB.","IMPORT_INVALID"));
    }
}
