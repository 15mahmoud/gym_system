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
    "spring.datasource.url=jdbc:h2:mem:orbit-member-password-tests;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop","gym.demo=true","gym.member.demo-sms=true","gym.member.password-enabled=true"
})
@AutoConfigureMockMvc
class MemberPasswordsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;


    private static final String GYM="/member/gyms/iron-house";
    private static final String OTHER="/member/gyms/pulse-studio";
    private static final String OLD="PublicTestPassphrase!12";
    private static final String NEW="PublicTestPassphrase!13";

    @Test void approvedIdentityAndEnrollmentReceiptAreBothRequiredBeforeHistoricalLink() throws Exception {
        var owner=staff("iron-house");
        var other=staff("pulse-studio");
        String phone="01057881021";
        String historicalName="Private Historical Fixture";
        long member=id(owner.post("/members",Map.of("name",historicalName,"phone",phone),201));
        var visitor=new Client();
        var publicGym=visitor.get(GYM,200);
        assertThat(publicGym.get("passwordEnrollment").asBoolean()).isTrue();
        assertThat(publicGym.get("smsAvailable").asBoolean()).isFalse();
        visitor.post(GYM+"/auth/start",Map.of("phone",phone),503);
        var receipt=visitor.post(GYM+"/auth/register",Map.of("name","New Applicant Fixture","phone",phone,"password",OLD),202);
        var duplicate=new Client().post(GYM+"/auth/register",Map.of("name","Different Applicant","phone",phone,"password",NEW),202);
        assertThat(receipt.get("status").asText()).isEqualTo(duplicate.get("status").asText());
        assertThat(receipt.fieldNames()).toIterable().containsExactlyInAnyOrder("status","reviewCode");
        assertThat(receipt.get("reviewCode").asText()).matches("[A-Z2-9]{12}");
        assertThat(receipt.get("reviewCode").asText()).isNotEqualTo(duplicate.get("reviewCode").asText());
        visitor.get("/member/auth/me",401);
        var pending=visitor.post(GYM+"/auth/login",Map.of("phone",phone,"password",OLD),200);
        assertThat(pending.get("linkStatus").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(pending.get("memberId").isNull()).isTrue();
        assertThat(pending.toString()).doesNotContain(historicalName);
        visitor.get("/member/memberships",403);
        visitor.get("/member-staff/links",401);
        var review=owner.get("/member-staff/links",200).get(0);
        assertThat(review.get("reviewProofRequired").asBoolean()).isTrue();
        String approval="/member-staff/links/"+id(review)+"/approve";
        other.post(approval,Map.of("reviewCode",receipt.get("reviewCode").asText()),404);
        owner.post(approval,Map.of(),409);
        owner.post(approval,Map.of("reviewCode",duplicate.get("reviewCode").asText()),409);
        owner.post(approval,Map.of("reviewCode",receipt.get("reviewCode").asText()),200);
        assertThat(visitor.get("/member/auth/me",200).get("memberId").asLong()).isEqualTo(member);
        assertThat(owner.get("/members",200).findValuesAsText("name")).contains(historicalName)
            .doesNotContain("New Applicant Fixture","Different Applicant");
        visitor.get("/member/memberships",200);
        new Client().post(OTHER+"/auth/login",Map.of("phone",phone,"password",OLD),401);
        new Client().post(GYM+"/auth/login",Map.of("phone",phone,"password",NEW),401);
    }

    @Test void trustedStaffReviewCreatesNewMemberOnlyOnce() throws Exception {
        var owner=staff("pulse-studio");
        var visitor=new Client();
        String phone="01157881022";
        var receipt=visitor.post(OTHER+"/auth/register",Map.of("name","New Person Fixture","phone",phone,"password",OLD),202);
        assertThat(owner.get("/members",200).findValuesAsText("name")).doesNotContain("New Person Fixture");
        var review=owner.get("/member-staff/links",200).get(0);
        assertThat(review.get("memberId").isNull()).isTrue();
        String approval="/member-staff/links/"+id(review)+"/approve";
        var body=Map.of("reviewCode",receipt.get("reviewCode").asText());
        var first=owner.post(approval,body,200);
        var repeated=owner.post(approval,body,200);
        assertThat(first.get("memberId")).isEqualTo(repeated.get("memberId"));
        assertThat(owner.get("/members",200).findValuesAsText("name")).containsOnlyOnce("New Person Fixture");
        var session=visitor.post(OTHER+"/auth/login",Map.of("phone",phone,"password",OLD),200);
        assertThat(session.get("memberId")).isEqualTo(first.get("memberId"));
    }

    @Test void recoveryRequiresStaffAndSameGymAndRevokesOldSessions() throws Exception {
        var owner=staff("iron-house");
        var outsider=staff("pulse-studio");
        String phone="01057881023";
        long member=id(owner.post("/members",Map.of("name","Existing Recovery Fixture","phone",phone),201));
        var c=new Client();
        String issue="/member-staff/accounts/"+member+"/recovery";
        outsider.post(issue,Map.of(),404);
        c.post(issue,Map.of(),401);
        String token=owner.post(issue,Map.of(),200).get("token").asText();
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        new Client().post(OTHER+"/auth/recover",Map.of("token",token,"password",OLD),400);
        c.post(GYM+"/auth/recover",Map.of("token",token,"password",OLD),204);
        c.get("/member/auth/me",401);
        c.post(GYM+"/auth/recover",Map.of("token",token,"password",NEW),400);
        c.post(GYM+"/auth/login",Map.of("phone",phone,"password",OLD),200);
        c.get("/member/memberships",200);
        String prior=owner.post(issue,Map.of(),200).get("token").asText();
        c.get("/member/auth/me",401);
        var rotating=owner.post(issue,Map.of(),200);
        String fresh=rotating.get("token").asText();
        assertThat(rotating.get("expiresInSeconds").asInt()).isEqualTo(900);
        c.post(GYM+"/auth/recover",Map.of("token",prior,"password",NEW),400);
        new Client().post(GYM+"/auth/login",Map.of("phone",phone,"password",OLD),401);
        new Client().post(GYM+"/auth/recover",Map.of("token",fresh,"password",NEW),204);
        c.get("/member/memberships",401);
        c.post(GYM+"/auth/login",Map.of("phone",phone,"password",NEW),200);
        c.get("/member/memberships",200);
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
