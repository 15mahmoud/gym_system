package com.gym.gym_system;

import java.io.*;
import java.math.BigDecimal;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;

final class ImportFile {
    static final int MAX_BYTES=512*1024, MAX_ROWS=500, MAX_COLUMNS=10, MAX_CELL=350;
    record Line(int row,List<String> cells,boolean formula){}
    private ImportFile(){}

    static List<Line> read(MultipartFile part) {
        String filename=part.getOriginalFilename()==null?"":part.getOriginalFilename().toLowerCase(Locale.ROOT);
        if(!filename.endsWith(".csv")&&!filename.endsWith(".xlsx")) throw error("Use a UTF-8 CSV or XLSX file.");
        if(part.isEmpty()||part.getSize()>MAX_BYTES) throw error("File must be no larger than 512 KB.");
        try {
            byte[] data=part.getBytes();
            if(data.length==0 || data.length>MAX_BYTES) throw error("File must be no larger than 512 KB.");
            return filename.endsWith(".xlsx") ? workbook(data) : csv(data);
        } catch(IOException ex){throw error("Unable to read this file.");}
    }

    private static List<Line> csv(byte[] bytes) throws CharacterCodingException {
        String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        if(text.startsWith("\uFEFF")) text=text.substring(1);
        if(text.indexOf(0)>=0) throw error("Use a UTF-8 CSV file.");
        List<Line> lines=new ArrayList<>();
        List<String> row=new ArrayList<>();
        var cell=new StringBuilder();
        int line=1,rowNumber=1; boolean quoted=false,afterQuote=false;
        for(int i=0;i<text.length();i++) {
            char c=text.charAt(i);
            if(quoted) {
                if(c=='"') {
                    if(i+1<text.length() && text.charAt(i+1)=='"') {cell.append('"');i++;}
                    else {quoted=false;afterQuote=true;}
                } else {
                    if(c=='\n') line++;
                    cell.append(c);
                }
            } else if(c==','||c=='\n'||c=='\r') {
                addCell(row,cell.toString());cell.setLength(0);afterQuote=false;
                if(c!=',') {
                    if(c=='\r' && i+1<text.length()&&text.charAt(i+1)=='\n') i++;
                    add(lines,rowNumber,row,false);row=new ArrayList<>();rowNumber=++line;
                }
            } else if(c=='"' && cell.length()==0&&!afterQuote) quoted=true;
            else if(c=='"' || afterQuote) throw error("Malformed quotes in CSV near row "+rowNumber+".");
            else cell.append(c);
            if(cell.length()>MAX_CELL) throw error("A cell exceeds "+MAX_CELL+" characters.");
        }
        if(quoted) throw error("Unclosed quoted cell in CSV.");
        if(!row.isEmpty()||cell.length()!=0||afterQuote) {addCell(row,cell.toString());add(lines,rowNumber,row,false);}
        return lines;
    }

    private static List<Line> workbook(byte[] data) {
        // Reject active content, high expansion, duplicates, unexpected package parts and traversal before POI.
        inspectZip(data);
        try(var w=new XSSFWorkbook(new ByteArrayInputStream(data))){
            if (!w.getExternalLinksTable().isEmpty()) throw error("Workbook cannot contain external links.");
            if(w.getNumberOfSheets()!=1 || w.isSheetHidden(0) || w.isSheetVeryHidden(0)) throw error("Use one visible worksheet only.");
            var sheet=w.getSheetAt(0);
            if(sheet.getLastRowNum()>MAX_ROWS) throw error("Use at most "+MAX_ROWS+" data rows.");
            if(sheet.getNumMergedRegions()>0) throw error("Merged cells are not supported.");
            List<Line> out=new ArrayList<>();
            for(var r:sheet) {
                if(r.getLastCellNum()>MAX_COLUMNS) throw error("Too many columns.");
                List<String> values=new ArrayList<>();boolean formula=false;
                for(int i=0;i<r.getLastCellNum();i++) {
                    Cell c=r.getCell(i,Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                    if(c==null) {addCell(values,"");continue;}
                    String value;
                    switch(c.getCellType()) {
                        case STRING -> value=c.getStringCellValue();
                        case NUMERIC -> {
                            double d=c.getNumericCellValue();
                            if(!Double.isFinite(d) || Math.abs(d)>=1e15) throw error("Write long numeric identifiers as text in Excel.");
                            value=DateUtil.isCellDateFormatted(c) ? c.getLocalDateTimeCellValue().toLocalDate().toString() :
                                BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
                        }
                        case FORMULA, ERROR -> { value="";formula=true; }
                        case BOOLEAN -> value=Boolean.toString(c.getBooleanCellValue());
                        default -> value="";
                    }
                    addCell(values,value);
                }
                add(out,r.getRowNum()+1,values,formula);
            }
            return out;
        } catch(ApiProblem e){throw e;}
        catch(IOException|RuntimeException e){throw error("Invalid or unsupported XLSX file.");}
    }

    private static void inspectZip(byte[] data) {
        try(var z=new ZipInputStream(new ByteArrayInputStream(data))) {
            int total=0;Set<String> names=new HashSet<>();byte[] buf=new byte[8192];
            for(ZipEntry entry;(entry=z.getNextEntry())!=null;){
                String name=entry.getName();
                if(entry.isDirectory() || names.size()==64 || !names.add(name) || name.contains("..") ||
                    !name.matches("(?i)(?:\\[Content_Types\\]\\.xml|_rels/\\.rels|docProps/(?:app|core|custom)\\.xml|xl/(?:workbook|styles|sharedStrings)\\.xml|xl/_rels/workbook\\.xml\\.rels|xl/worksheets/sheet[0-9]+\\.xml|xl/theme/theme[0-9]+\\.xml)"))
                    throw error("XLSX contains unsupported workbook parts.");
                int size=0;
                boolean relationships=name.toLowerCase(Locale.ROOT).endsWith(".rels");
                var rel=relationships?new ByteArrayOutputStream():null;
                for(int n;(n=z.read(buf))!=-1;){
                    size+=n;total+=n;
                    if(size>2*1024*1024 || total>8*1024*1024 || (relationships&&size>64*1024))
                        throw error("XLSX exceeds unpacked size limits.");
                    if(relationships) rel.write(buf,0,n);
                }
                if(relationships) validateRelationships(rel.toByteArray());
            }
            if(!names.contains("[Content_Types].xml")||!names.contains("xl/workbook.xml")) throw error("Invalid XLSX file.");
        } catch(IOException|IllegalArgumentException e){throw error("Invalid XLSX file.");}
    }
    private static void validateRelationships(byte[] bytes) {
        try {
            var factory=javax.xml.parsers.DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
            factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD,"");
            factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            var items=factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes)).getElementsByTagNameNS("*","Relationship");
            for(int i=0;i<items.getLength();i++){
                var e=(org.w3c.dom.Element)items.item(i);
                String target=e.getAttribute("Target");
                if("External".equalsIgnoreCase(e.getAttribute("TargetMode")) || target.startsWith("//") || target.contains(":"))
                    throw error("Workbook cannot contain external links.");
            }
        } catch(ApiProblem e){throw e;}
        catch(javax.xml.parsers.ParserConfigurationException|org.xml.sax.SAXException|IOException e){throw error("Invalid XLSX relationships.");}
    }

    private static void addCell(List<String> cells,String value){
        if(cells.size()>=MAX_COLUMNS || value.length()>MAX_CELL) throw error("A row or cell exceeds the import limits.");
        cells.add(value);
    }
    private static void add(List<Line> target,int row,List<String> cells,boolean formula){
        if(row>MAX_ROWS+1) throw error("Use at most "+MAX_ROWS+" data rows.");
        if(formula || cells.stream().anyMatch(s->!s.isBlank())) target.add(new Line(row,List.copyOf(cells),formula));
    }
    static ApiProblem error(String message){return ImportMembers.invalid(message);}
}
