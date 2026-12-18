package com.gym.gym_system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:import-test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop","gym.demo=true"})
@AutoConfigureMockMvc
class ImportMembersTest {
    static final String ROOT="/api/imports/members";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void realXlsxIsExplicitAndOpeningPaidIsNotRevenue() throws Exception {
        var owner=login("iron-house","owner");
        var other=login("pulse-studio","owner");
        var desk=login("iron-house","reception");
        var template=owner.run(get(ROOT+"/template"),200).getResponse();
        assertThat(template.getContentAsString(StandardCharsets.UTF_8)).startsWith("\uFEFFname,phone,email,plan,startDate,endDate,price,paid");
        desk.run(get(ROOT+"/template"),403);
        long paymentsBefore=owner.get("/api/payments").size();
        var day=LocalDate.now(ZoneId.of("Africa/Cairo")).toString();
        byte[] workbook;
        try(var book=new XSSFWorkbook();var bytes=new ByteArrayOutputStream()){
            var sheet=book.createSheet("Members");
            var row=sheet.createRow(0);String[] headers={"name","phone","email","plan","startDate","endDate","price","paid"};
            for(int i=0;i<headers.length;i++) row.createCell(i).setCellValue(headers[i]);
            row=sheet.createRow(1);row.createCell(0).setCellValue("Opening Member");
            row.createCell(1).setCellValue(1092305432L);
            row.createCell(2).setCellValue("opening@example.com");
            row.createCell(3).setCellValue("Monthly Access");row.createCell(4).setCellValue(day);
            row.createCell(6).setCellValue(650);row.createCell(7).setCellValue(250);
            book.write(bytes);workbook=bytes.toByteArray();
        }
        var preview=owner.upload("members.xlsx",workbook,200);
        assertThat(preview.get("valid").asInt()).isEqualTo(1);
        assertThat(owner.get("/api/members").toString()).doesNotContain("Opening Member");
        String token=preview.get("token").asText();
        other.post(ROOT+"/commit",Map.of("token",token),409);
        login("iron-house","owner").post(ROOT+"/commit",Map.of("token",token),409);
        var commit=owner.post(ROOT+"/commit",Map.of("token",token),200);
        assertThat(commit.get("createdMemberships").asInt()).isEqualTo(1);
        owner.post(ROOT+"/commit",Map.of("token",token),409);
        assertThat(owner.get("/api/payments").size()).isEqualTo(paymentsBefore);
        assertThat(owner.get("/api/members").toString()).contains("Opening Member");
        assertThat(owner.get("/api/memberships").get(0).get("balance").decimalValue()).isEqualByComparingTo("400.00");
        assertThat(other.get("/api/members").toString()).doesNotContain("Opening Member");
    }

    @Test void csvAndFormulaErrorsAndChangedPreviewNeverWritePartialRows() throws Exception {
        var owner=login("iron-house","owner");
        var duplicate=owner.csv("\uFEFFname,phone\r\n\"Member, Duplicate\",01092305454\r\nSecond,+٢٠١٠٩٢٣٠٥٤٥٤\r\n",200);
        assertThat(duplicate.get("token").isNull()).isTrue();
        assertThat(duplicate.get("invalid").asInt()).isEqualTo(2);
        byte[] formula;
        try(var book=new XSSFWorkbook();var bytes=new ByteArrayOutputStream()){
            var sheet=book.createSheet("Members");
            var header=sheet.createRow(0);header.createCell(0).setCellValue("name");header.createCell(1).setCellValue("phone");
            var row=sheet.createRow(1);row.createCell(0).setCellFormula("1+2");row.createCell(1).setCellValue("01092205455");
            book.write(bytes);formula=bytes.toByteArray();
        }
        assertThat(owner.upload("formula.xlsx",formula,200).get("invalid").asInt()).isEqualTo(1);
        var clean=owner.csv("name,phone\nImport Batch A,01092305450\nImport Batch B,01092305451\n",200);
        assertThat(clean.get("invalid").asInt()).isZero();
        owner.post("/api/members",Map.of("name","Changed Inventory","phone","+201092305451"),201);
        assertThat(owner.post(ROOT+"/commit",Map.of("token",clean.get("token").asText()),409)
            .get("code").asText()).isEqualTo("IMPORT_CHANGED");
        assertThat(owner.get("/api/members").toString()).doesNotContain("Import Batch A","Import Batch B");
    }

    private Client login(String gym,String role)throws Exception {
        var client=new Client();
        client.post("/api/auth/login",Map.of("gymSlug",gym,"username",role,"password",
            role.equals("owner")?"GymDeskOwner!2026":"GymDeskDesk!2026"),200);
        return client;
    }

    private class Client {
        MockHttpSession session;Cookie csrf;
        JsonNode csv(String input,int status)throws Exception{return upload("members.csv",input.getBytes(StandardCharsets.UTF_8),status);}
        JsonNode upload(String name,byte[] bytes,int status)throws Exception {
            var req=multipart(ROOT+"/preview").file(new MockMultipartFile("file",name,"application/octet-stream",bytes));
            return json.readTree(run(req,status).getResponse().getContentAsString());
        }
        JsonNode get(String path)throws Exception{return json.readTree(run(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path),200).getResponse().getContentAsString());}
        JsonNode post(String path,Map<String,?> data,int status)throws Exception{
            return json.readTree(run(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(data)),status).getResponse().getContentAsString());
        }
        MvcResult run(MockHttpServletRequestBuilder req,int status)throws Exception{
            if(csrf==null){
                var init=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/auth/csrf")).andReturn();
                csrf=init.getResponse().getCookie("XSRF-TOKEN");
            }
            req.cookie(csrf).header("X-XSRF-TOKEN",csrf.getValue());
            if(session!=null) req.session(session);
            var res=mvc.perform(req).andReturn();
            session=(MockHttpSession)res.getRequest().getSession(false);
            Cookie next=res.getResponse().getCookie("XSRF-TOKEN");
            if(next!=null) csrf=next.getMaxAge()==0?null:next;
            assertThat(res.getResponse().getStatus()).withFailMessage("%s: expected %d, got %d (%s)",
                res.getRequest().getRequestURI(),status,res.getResponse().getStatus(),res.getResponse().getContentAsString()).isEqualTo(status);
            return res;
        }
    }
}
