package com.gym.gym_system;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.Cookie;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:orbit-member-tests;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop","gym.demo=true","gym.member.demo-sms=true"
})
@AutoConfigureMockMvc
class MemberPortalTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test void historicalLinkRequiresStaffAndSessionAndTenantStaySeparated() throws Exception {
        Client owner=staff("iron-house");
        Client other=staff("pulse-studio");
        long id=id(owner.post("/members",Map.of("name","Private Historical Name","phone","01059301234"),201));
        Client actor=new Client();
        String otp="/member/gyms/iron-house/auth/";
        var challenge=actor.post(otp+"start",Map.of("phone","+٢٠١٠٥٩٣٠١٢٣٤"),200);
        var code=Map.of("challengeId",challenge.get("challengeId").asText(),"code",challenge.get("demoCode").asText(),"name","Member Supplied Name");
        assertThat(challenge.has("memberId")).isFalse();
        new Client().post(otp+"verify",code,401); // no challenge browser
        actor.post("/member/gyms/pulse-studio/auth/verify",code,401);
        var account=actor.post(otp+"verify",code,200);
        assertThat(account.get("linkStatus").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(account.get("memberId").isNull()).isTrue();
        assertThat(account.toString()).doesNotContain("Private Historical Name");
        actor.get("/member/memberships",403);
        actor.get("/members",401);
        actor.get("/member-staff/links",401);
        owner.get("/member/auth/me",401);
        long link=id(owner.get("/member-staff/links",200).get(0));
        other.post("/member-staff/links/"+link+"/approve",Map.of(),404);
        owner.post("/member-staff/links/"+link+"/reject",Map.of(),200);
        var rejected=actor.get("/member/auth/me",200);
        assertThat(rejected.get("linkStatus").asText()).isEqualTo("REJECTED");
        assertThat(rejected.get("memberId").isNull()).isTrue();
        assertThat(rejected.toString()).doesNotContain("Private Historical Name");
        actor.get("/member/memberships",403);
        owner.post("/member-staff/links/"+link+"/approve",Map.of(),200);
        assertThat(actor.get("/member/auth/me",200).get("memberId").asLong()).isEqualTo(id);
        actor.get("/member/memberships",200);
        owner.call(HttpMethod.PUT,"/members/"+id,Map.of("name","Private Historical Name","phone","01059309234"),200);
        actor.get("/member/memberships",401);
        actor.get("/member/auth/me",401);
        actor.post(otp+"verify",code,401); // One-time proof cannot be replayed after use.
    }

    @Test void confirmedOfflinePurchaseBooksClassWithoutDoubleCrediting() throws Exception {
        Client owner=staff("pulse-studio");
        String gym="/member/gyms/pulse-studio";
        Client actor=new Client();
        var challenge=actor.post(gym+"/auth/start",Map.of("phone","01159301235"),200);
        var account=actor.post(gym+"/auth/verify",Map.of("challengeId",challenge.get("challengeId").asText(),
            "code",challenge.get("demoCode").asText(),"name","Member Test Account"),200);
        assertThat(account.get("linkStatus").asText()).isEqualTo("ACTIVE");
        long plan=id(actor.get(gym,200).get("plans").get(0));
        LocalDate tomorrow=LocalDate.now(ZoneId.of("Africa/Cairo")).plusDays(1);
        long cl=id(owner.post("/classes",Map.of("name","Portal Test","trainer","Coach","startsAt",tomorrow+"T16:30","capacity",2),201));
        String book="/member/classes/"+cl+"/bookings";
        assertThat(actor.post(book,Map.of(),409).get("code").asText()).isEqualTo("NO_ACTIVE_MEMBERSHIP");
        long purchase=id(actor.post("/member/requests",Map.of("planId",plan,"method","VODAFONE_CASH","reference","TEST-20"),200));
        String approve="/member-staff/requests/"+purchase+"/approve";
        owner.post(approve,Map.of(),200);
        owner.post(approve,Map.of(),200);
        var memberships=actor.get("/member/memberships",200);
        assertThat(memberships.size()).isEqualTo(1);
        assertThat(memberships.get(0).get("balance").decimalValue()).isEqualByComparingTo("0");
        long booking=id(actor.post(book,Map.of(),200));
        actor.post(book,Map.of(),409);
        assertThat(actor.get("/member/classes",200).toString()).contains("\"myBookingId\":"+booking);
        actor.call(HttpMethod.DELETE,book+"/"+booking,null,204);
    }

    @Test void checkInCodeIsPersonalTenantBoundAndSingleUse() throws Exception {
        Client owner=staff("iron-house"), other=staff("pulse-studio");
        Client actor=new Client();
        String endpoint="/member/gyms/iron-house/auth/";
        var challenge=actor.post(endpoint+"start",Map.of("phone","01593841183"),200);
        var account=actor.post(endpoint+"verify",Map.of("challengeId",challenge.get("challengeId").asText(),
            "code",challenge.get("demoCode").asText(),"name","Synthetic attendance member"),200);
        long member=account.get("memberId").asLong();
        assertThat(actor.post("/member/check-in-code",Map.of(),409).get("code").asText()).isEqualTo("NO_ACTIVE_MEMBERSHIP");
        long plan=id(owner.get("/plans",200).get(0));
        owner.post("/memberships",Map.of("memberId",member,"planId",plan,"startDate",LocalDate.now(ZoneId.of("Africa/Cairo"))),201);
        String previous=actor.post("/member/check-in-code",Map.of(),200).get("token").asText();
        String token=actor.post("/member/check-in-code",Map.of(),200).get("token").asText();
        assertThat(token).matches("[A-Za-z0-9_-]{43}").isNotEqualTo(previous);
        assertThat(owner.post("/check-ins/scan",Map.of("token",previous),409).get("code").asText()).isEqualTo("QR_INVALID");
        assertThat(other.post("/check-ins/scan",Map.of("token",token),409).get("code").asText()).isEqualTo("QR_INVALID");
        assertThat(actor.post("/check-ins/scan",Map.of("token",token),401).get("code").asText()).isEqualTo("UNAUTHENTICATED");
        var entry=owner.post("/check-ins/scan",Map.of("token",token),201);
        assertThat(entry.get("memberId").asLong()).isEqualTo(member);
        assertThat(entry.get("method").asText()).isEqualTo("QR");
        assertThat(owner.post("/check-ins/scan",Map.of("token",token),409).get("code").asText()).isEqualTo("ALREADY_CHECKED_IN");
    }

    private long id(JsonNode n){return n.get("id").asLong();}
    private Client staff(String gym)throws Exception{
        var c=new Client();c.post("/auth/login",Map.of("gymSlug",gym,"username","owner","password","GymDeskOwner!2026"),200);return c;
    }
    private class Client {
        Cookie cookie;
        MockHttpSession session;
        JsonNode get(String path,int status)throws Exception{return call(HttpMethod.GET,path,null,status);}
        JsonNode post(String path,Object data,int status)throws Exception{return call(HttpMethod.POST,path,data,status);}
        JsonNode call(HttpMethod method,String path,Object data,int status)throws Exception{
            if(method!=HttpMethod.GET && cookie==null) get("/auth/csrf",200);
            var req=request(method,"/api"+path);
            if(session!=null) req.session(session);
            if(cookie!=null) {
                req.cookie(cookie);
                if(method!=HttpMethod.GET) req.header("X-XSRF-TOKEN",cookie.getValue());
            }
            if(data!=null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(data));
            var res=mvc.perform(req).andReturn();
            session=(MockHttpSession)res.getRequest().getSession(false);
            var next=res.getResponse().getCookie("XSRF-TOKEN");
            if(next!=null) cookie=next.getMaxAge()==0?null:next;
            var body=res.getResponse().getContentAsString();
            assertThat(res.getResponse().getStatus()).withFailMessage("%s %s: expected %s, got %s (%s)",
                method,path,status,res.getResponse().getStatus(),body).isEqualTo(status);
            return body.isBlank()?null:json.readTree(body);
        }
    }
}
