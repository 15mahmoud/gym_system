package com.gym.gym_system;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:gymdesk-test;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "gym.demo=true", "gym.payment.allow-simulation=true"
})
@AutoConfigureMockMvc
class GymIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private final LocalDate today = LocalDate.now(ZoneId.of("Africa/Cairo"));

    @Test void receptionMayWorkRenewalsButCannotReadOrChangeOwnerSettings() throws Exception {
        Client owner = login("iron-house", "owner");
        Client reception = login("iron-house", "reception");
        owner.get("/renewals/settings", 200);
        reception.get("/renewals", 200);
        reception.get("/renewals/settings", 403);
        reception.write(HttpMethod.PUT, "/renewals/settings", Map.of("enabled", true,"daysBefore", 3,"notifyOnExpiry",true),403);
    }

    @Test void separatesAccountsAndRejectsForeignIdsForReadsAndWrites() throws Exception {
        Client a = login("iron-house", "owner");
        Client b = login("pulse-studio", "owner");
        assertThat(a.get("/auth/me", 200).get("gymSlug").asText()).isEqualTo("iron-house");
        assertThat(b.get("/auth/me", 200).get("gymSlug").asText()).isEqualTo("pulse-studio");

        long aMember = id(a.get("/members", 200).get(0));
        long bMember = id(b.get("/members", 200).get(0));
        long bPlan = id(b.get("/plans", 200).get(0));
        long aMembership = id(a.get("/memberships", 200).get(0));
        long aClass = id(a.get("/classes", 200).get(0));
        long bClass = id(b.get("/classes", 200).get(0));
        long aBooking = id(a.get("/classes/" + aClass + "/bookings", 200).get(0));

        assertThat(aMember).isNotEqualTo(bMember);
        assertThat(a.get("/members", 200).toString()).doesNotContain("Yara Sami");
        assertThat(b.get("/members", 200).toString()).doesNotContain("Mariam Adel");
        b.post("/members/" + aMember + "/archive", Map.of(), 404);
        b.put("/members/" + aMember, Map.of("name","Other","phone","000123456"), 404);
        b.post("/memberships", Map.of("memberId",aMember, "planId",bPlan,"startDate",today),404);
        b.post("/memberships", Map.of("memberId",bMember, "planId",id(a.get("/plans", 200).get(0)), "startDate",today),404);
        b.post("/memberships/" + aMembership + "/cancel", Map.of(), 404);
        b.post("/payments", Map.of("membershipId",aMembership,"amount",1,"method","CASH"),404);
        b.post("/check-ins", Map.of("memberId",aMember),404);
        b.get("/classes/" + aClass + "/bookings",404);
        b.post("/classes/" + bClass + "/bookings",Map.of("memberId",aMember),404);
        b.delete("/classes/" + bClass + "/bookings/" + aBooking,404);
        var invalid = b.post("/members", Map.of("name","Tampered","phone","000123456", "gymId",1),400);
        assertThat(invalid.get("code").asText()).isEqualTo("INVALID_INPUT");
    }

    @Test void registersAndExercisesDeskBusinessRules() throws Exception {
        Client client = register("test-workflow");
        assertThat(client.get("/members",200).isEmpty()).isTrue();
        assertThat(client.get("/dashboard",200).get("members").asInt()).isZero();
        long member = id(client.post("/members",Map.of("name","Test Member","phone","0009876543"),201));
        assertThat(client.post("/members",Map.of("name","Test Duplicate","phone","٠٠٠ ٩٨٧٦٥٤٣"),409)
            .get("code").asText()).isEqualTo("MEMBER_PHONE_EXISTS");
        long plan = id(client.post("/plans",Map.of("name","Monthly","durationDays",30,"price",650,"active",true),201));
        long membership = id(client.post("/memberships",Map.of("memberId",member,"planId",plan,"startDate",today),201));
        assertThat(client.post("/memberships",Map.of("memberId",member,"planId",plan,"startDate",today.plusDays(3)),409)
            .get("code").asText()).isEqualTo("MEMBERSHIP_OVERLAP");
        assertThat(client.post("/memberships/"+membership+"/freeze",Map.of(),200).get("status").asText()).isEqualTo("FROZEN");
        client.post("/check-ins", Map.of("memberId",member),409);
        assertThat(client.post("/memberships/"+membership+"/resume",Map.of(),200).get("status").asText()).isEqualTo("ACTIVE");
        client.post("/check-ins", Map.of("memberId",member),201);
        assertThat(client.post("/check-ins", Map.of("memberId",member),409).get("code").asText()).isEqualTo("ALREADY_CHECKED_IN");
        client.post("/payments", Map.of("membershipId",membership,"amount",300,"method","CARD"),201);
        assertThat(client.get("/memberships",200).get(0).get("balance").asInt()).isEqualTo(350);
        assertThat(client.post("/payments",Map.of("membershipId",membership,"amount",400,"method","CASH"),409)
            .get("code").asText()).isEqualTo("OVERPAYMENT");

        long nextMember = id(client.post("/members",Map.of("name","Second Member","phone","0009876544"),201));
        client.post("/memberships",Map.of("memberId",nextMember,"planId",plan,"startDate",today),201);
        long classId = id(client.post("/classes",Map.of("name","Spin","trainer","Test Coach","startsAt",today.plusDays(1).atTime(18,0),"capacity",1),201));
        String bookings = "/classes/"+classId+"/bookings";
        long booking = id(client.post(bookings,Map.of("memberId",member),201));
        assertThat(client.post(bookings, Map.of("memberId",nextMember),409).get("code").asText()).isEqualTo("CLASS_FULL");
        client.delete(bookings+"/"+booking,204);
        client.post(bookings, Map.of("memberId",nextMember),201);

        client.post("/expenses",Map.of("title","Light","category","Utilities","amount",50,"date",today),201);
        JsonNode dashboard = client.get("/dashboard",200);
        assertThat(dashboard.get("revenueThisMonth").asInt()).isEqualTo(300);
        assertThat(dashboard.get("expensesThisMonth").asInt()).isEqualTo(50);
    }

    @Test void serverEnforcesStaffPermissionsAndCsrf() throws Exception {
        Client client = login("pulse-studio","reception");
        client.get("/expenses",403);
        client.get("/staff",403);
        client.post("/plans", Map.of("name","No access","price",10,"durationDays",30), 403);
        assertThat(client.get("/dashboard",200).get("revenueThisMonth").isNull()).isTrue();
        MvcResult noToken = mvc.perform(post("/api/members").session(client.session)
            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"No token\",\"phone\":\"0009876545\"}")).andReturn();
        assertThat(noToken.getResponse().getStatus()).isEqualTo(403);
        client.post("/auth/logout",Map.of(),204);
        assertThat(mvc.perform(get("/api/auth/me")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test void resettingStaffPasswordRevokesOldSession() throws Exception {
        Client owner=register("staff-credential-version");
        long deskId=id(owner.post("/staff",Map.of("username","desk","displayName","Desk",
            "role","RECEPTION","password","UnitTest-FirstPass-01"),201));
        Client desk=new Client();
        desk.token();
        var attempt=Map.of("gymSlug","staff-credential-version","username","desk","password","UnitTest-FirstPass-01");
        desk.post("/auth/login",attempt,200);
        desk.get("/auth/me",200);
        owner.put("/staff/"+deskId,Map.of("displayName","Desk","role","RECEPTION","active",true,
            "password","UnitTest-SecondPass-02"),200);
        desk.get("/auth/me",401);
        desk.token();
        desk.post("/auth/login",attempt,401);
        desk.post("/auth/login",Map.of("gymSlug","staff-credential-version","username","desk",
            "password","UnitTest-SecondPass-02"),200);
        desk.get("/auth/me",200);
    }

    @Test void ownerCannotRemoveLastOwnerAndSignupSlugMustBeUnique() throws Exception {
        Client client = register("test-permissions");
        long owner = id(client.get("/staff",200).get(0));
        assertThat(client.put("/staff/"+owner,Map.of("displayName","Demo Owner","role","RECEPTION","active",true),409)
            .get("code").asText()).isEqualTo("LAST_OWNER");
        long desk = id(client.post("/staff",Map.of("username","desk","displayName","Desk",
            "role","RECEPTION","password","TestDeskPassword-2026"),201));
        var deskSession = new Client();
        deskSession.token();
        deskSession.post("/auth/login",Map.of("gymSlug","test-permissions","username","desk",
            "password","TestDeskPassword-2026"),200);
        deskSession.get("/members",200);
        client.put("/staff/"+desk,Map.of("displayName","Desk","role","RECEPTION","active",false),200);
        deskSession.get("/members",401);
        var duplicate = new Client();
        duplicate.token();
        assertThat(duplicate.post("/auth/register",signup("test-permissions"),409).get("code").asText())
            .isEqualTo("GYM_SLUG_EXISTS");
    }

    @Test void saasBillingKeepsPlatformSeparateAndProcessesEachChargeOnlyOnce() throws Exception {
        Client owner=register("saas-test");
        String api="/platform";
        var plans=owner.get(api+"/plans",200);
        long planId=id(plans.get(0));
        var before=owner.get(api+"/billing",200);
        assertThat(before.get("status").asText()).isEqualTo("TRIAL");
        assertThat(LocalDate.parse(before.get("trialEndsOn").asText())).isEqualTo(today.plusDays(13));
        owner.get(api+"/admin/dashboard",401);
        Client other=login("pulse-studio","reception");
        other.get(api+"/billing",403);

        var checkout=Map.of("planId",planId,"period","MONTHLY","method","CARD","requestId","test-card");
        var paid=owner.post(api+"/billing/checkout",checkout,200);
        assertThat(paid.get("status").asText()).isEqualTo("PAID");
        assertThat(paid.get("amount").decimalValue()).isEqualByComparingTo(plans.get(0).get("monthlyPrice").decimalValue());
        assertThat(id(owner.post(api+"/billing/checkout",checkout,200))).isEqualTo(id(paid));
        owner.post(api+"/billing/checkout",Map.of("planId",planId,"period","YEARLY","method","CARD","requestId","test-card"),409);
        LocalDate paidThrough=LocalDate.parse(owner.get(api+"/billing",200).get("paidThrough").asText());
        assertThat(paidThrough).isEqualTo(today.plusDays(14).plusMonths(1).minusDays(1));
        var pending=owner.post(api+"/billing/checkout",Map.of("planId",planId,"period","YEARLY","method","BANK_TRANSFER",
            "reference","Demo-ref","requestId","test-transfer"),200);
        assertThat(pending.get("status").asText()).isEqualTo("PENDING");
        assertThat(owner.get(api+"/billing",200).get("paidThrough").asText()).isEqualTo(paidThrough.toString());
        Client admin=new Client();
        admin.token();
        admin.post(api+"/auth/login",Map.of("username","platform","password","OrbitAdmin!2026"),200);
        admin.token();
        admin.get("/members",401);
        admin.get("/auth/me",401);
        admin.get(api+"/billing",401);
        admin.get(api+"/admin/dashboard",200);
        admin.post(api+"/admin/gyms/saas-test/suspend",Map.of(),200);
        assertThat(owner.get(api+"/billing",200).get("canOperate").asBoolean()).isFalse();
        owner.get("/members",200);
        assertThat(owner.post("/members",Map.of("name","Blocked","phone","000123456"),403).get("code").asText()).isEqualTo("GYM_SUSPENDED");
        assertThat(admin.post(api+"/admin/payments/"+id(pending)+"/approve",Map.of(),200).get("status").asText()).isEqualTo("PAID");
        admin.post(api+"/admin/payments/"+id(pending)+"/approve",Map.of(),409);
        assertThat(owner.get(api+"/billing",200).get("status").asText()).isEqualTo("SUSPENDED");
        assertThat(owner.get(api+"/billing",200).get("paidThrough").asText()).isEqualTo(paidThrough.plusYears(1).toString());
        admin.post(api+"/admin/gyms/saas-test/restore",Map.of(),200);
        owner.post("/members",Map.of("name","Restored","phone","000123456"),201);
        assertThat(owner.get("/payments",200).isEmpty()).isTrue();

        owner.post(api+"/auth/login",Map.of("username","platform","password","OrbitAdmin!2026"),200);
        owner.token();
        owner.get("/auth/me",200);
        owner.get(api+"/auth/me",200);
        owner.post(api+"/auth/logout",Map.of(),204);
        owner.token();
        owner.get("/auth/me",200);
        owner.get(api+"/auth/me",401);
    }

    @Test void expiredGymCanReadAndRenewButCannotModifyOperationalRecords() throws Exception {
        Client owner=register("saas-expiry");
        jdbc.update("update saas_subscriptions set trial_ends_on=? where gym_id=(select id from gyms where slug=?)",
            today.minusDays(1),"saas-expiry");
        var state=owner.get("/platform/billing",200);
        assertThat(state.get("status").asText()).isEqualTo("EXPIRED");
        owner.get("/members",200);
        assertThat(owner.post("/members",Map.of("name","Blocked","phone","000123456"),403).get("code")
            .asText()).isEqualTo("SUBSCRIPTION_REQUIRED");
        long plan=id(owner.get("/platform/plans",200).get(0));
        owner.post("/platform/billing/checkout",Map.of("planId",plan,"period","MONTHLY","method","WALLET",
            "requestId","renew-wallet"),200);
        assertThat(owner.get("/platform/billing",200).get("status").asText()).isEqualTo("ACTIVE");
        owner.post("/members",Map.of("name","Renewed","phone","000123456"),201);
        assertThat(login("iron-house","owner").get("/platform/billing",200).get("status").asText()).isEqualTo("LEGACY");
    }

    @Test void platformCanRecordConfirmedOfflinePaymentsAndGymCanRecordVodafoneCash() throws Exception {
        Client owner=register("saas-offline");
        long plan=id(owner.get("/platform/plans",200).get(0));
        owner.post("/platform/billing/checkout",Map.of("planId",plan,"period","MONTHLY",
            "method","VODAFONE_CASH","requestId","bad-self-checkout"),400);
        var manual=Map.of("gymSlug","saas-offline","planId",plan,"period","MONTHLY","method","VODAFONE_CASH",
            "reference","Receipt-84","requestId","admin-wallet-84");
        owner.post("/platform/admin/payments/manual",manual,401);
        Client admin=new Client();
        admin.token();
        admin.post("/platform/auth/login",Map.of("username","platform","password","OrbitAdmin!2026"),200);
        admin.token();
        var managed=admin.post("/platform/admin/gyms",signup("operator-created-gym"),201);
        assertThat(managed.get("gymSlug").asText()).isEqualTo("operator-created-gym");
        assertThat(managed.has("password")).isFalse();
        admin.get("/auth/me",401);
        Client managedOwner=new Client(); managedOwner.token();
        managedOwner.post("/auth/login",Map.of("gymSlug","operator-created-gym","username","owner","password","DemoPassword-2026"),200);
        managedOwner.get("/platform/admin/dashboard",401);
        var result=admin.post("/platform/admin/payments/manual",manual,200);
        assertThat(result.get("status").asText()).isEqualTo("PAID");
        assertThat(result.get("method").asText()).isEqualTo("VODAFONE_CASH");
        assertThat(id(admin.post("/platform/admin/payments/manual",manual,200))).isEqualTo(id(result));
        assertThat(owner.get("/platform/billing",200).get("payments").size()).isEqualTo(1);
        assertThat(owner.get("/platform/billing",200).get("status").asText()).isEqualTo("ACTIVE");
        long member=id(owner.post("/members",Map.of("name","Cash Example","phone","000123456"),201));
        long membershipPlan=id(owner.post("/plans",Map.of("name","Monthly","durationDays",30,"price",650,"active",true),201));
        long membership=id(owner.post("/memberships",Map.of("memberId",member,"planId",membershipPlan,"startDate",today),201));
        var fee=owner.post("/payments",Map.of("membershipId",membership,"method","VODAFONE_CASH","amount",650),201);
        assertThat(fee.get("method").asText()).isEqualTo("VODAFONE_CASH");
        assertThat(owner.get("/platform/billing",200).get("payments").size()).isEqualTo(1);
    }

    @Test void classCoverageAndOptionalBookingsDoNotBlockAttendance() throws Exception {
        Client owner=register("gym-optional-classes");
        long member=id(owner.post("/members",Map.of("name","One-day member","phone","01005250318"),201));
        long plan=id(owner.post("/plans",Map.of("name","One day","durationDays",1,"price",0,"active",true),201));
        owner.post("/memberships",Map.of("memberId",member,"planId",plan,"startDate",today),201);
        var cls=owner.post("/classes",Map.of("name","Tomorrow","trainer","Coach","startsAt",today.plusDays(1).atTime(18,0),"capacity",3),201);
        String book="/classes/"+id(cls)+"/bookings";
        assertThat(owner.post(book,Map.of("memberId",member),409).get("code").asText()).isEqualTo("NO_ACTIVE_MEMBERSHIP");
        assertThat(owner.put("/gym-settings",Map.of("bookingsEnabled",false),200).get("bookingsEnabled").asBoolean()).isFalse();
        assertThat(owner.get("/classes",200).isEmpty()).isTrue();
        assertThat(owner.post(book,Map.of("memberId",member),409).get("code").asText()).isEqualTo("BOOKINGS_DISABLED");
        long visit=id(owner.post("/check-ins",Map.of("memberId",member),201));
        assertThat(owner.get("/dashboard",200).get("checkInsToday").asInt()).isEqualTo(1);
        var corrected=owner.post("/check-ins/"+visit+"/void",Map.of("reason","Wrong attendee initially selected"),200);
        assertThat(corrected.get("voidedAt").isNull()).isFalse();
        assertThat(corrected.get("correctionReason").asText()).isEqualTo("Wrong attendee initially selected");
        assertThat(owner.get("/dashboard",200).get("checkInsToday").asInt()).isZero();
        assertThat(id(owner.post("/check-ins",Map.of("memberId",member),201))).isNotEqualTo(visit);
        assertThat(owner.get("/check-ins",200).size()).isEqualTo(2);
    }

    @Test void archivePreservesWorkspaceAndDoesNotLiftSeparateSuspension() throws Exception {
        Client owner=register("gym-pilot-archive");
        owner.post("/members",Map.of("name","Synthetic member","phone","01105610682"),201);
        Client admin=new Client();
        admin.token();
        admin.post("/platform/auth/login",Map.of("username","platform","password","OrbitAdmin!2026"),200);
        admin.token();
        String gym="/platform/admin/gyms/gym-pilot-archive";
        assertThat(admin.put(gym,Map.of("name","Renamed Pilot Gym"),200).get("gymName").asText()).isEqualTo("Renamed Pilot Gym");
        admin.post(gym+"/suspend",Map.of(),200);
        var archived=admin.post(gym+"/archive",Map.of("reason","Pilot paused"),200);
        assertThat(archived.get("archived").asBoolean()).isTrue();
        assertThat(archived.get("canOperate").asBoolean()).isFalse();
        owner.get("/members",401);
        owner.get("/member/gyms/gym-pilot-archive",404);
        assertThat(admin.post(gym+"/unarchive",Map.of("reason","Pilot resumed"),200).get("canOperate").asBoolean()).isFalse();
        admin.post(gym+"/restore",Map.of(),200);
        assertThat(owner.post("/auth/login",Map.of("gymSlug","gym-pilot-archive","username","owner","password","DemoPassword-2026"),200)
            .get("gymName").asText()).isEqualTo("Renamed Pilot Gym");
        owner.token();
        assertThat(owner.get("/members",200).size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from platform_gym_audit a join gyms g on g.id=a.gym_id where g.slug=?",Integer.class,"gym-pilot-archive"))
            .isEqualTo(5);
    }

    private long id(JsonNode node) { return node.get("id").asLong(); }

    private Client login(String slug, String user) throws Exception {
        Client client = new Client();
        client.token();
        client.post("/auth/login",Map.of("gymSlug",slug,"username",user,"password",
            user.equals("owner") ? "GymDeskOwner!2026" : "GymDeskDesk!2026"),200);
        client.token();
        return client;
    }

    private Map<String,String> signup(String slug) {
        return Map.of("gymName", "Test Gym", "gymSlug",slug,"username","owner",
            "displayName","Demo Owner","password","DemoPassword-2026");
    }
    private Client register(String slug) throws Exception {
        Client client = new Client();
        client.token();
        client.post("/auth/register", signup(slug),201);
        client.token();
        return client;
    }

    private class Client {
        Cookie cookie;
        MockHttpSession session;

        void token() throws Exception {
            var request = getBuilder("/auth/csrf");
            MvcResult result = mvc.perform(request).andReturn();
            assertThat(result.getResponse().getStatus()).isEqualTo(200);
            var next = result.getResponse().getCookie("XSRF-TOKEN");
            if (next != null) cookie = next;
            assertThat(cookie.getValue()).isEqualTo(json.readTree(result.getResponse().getContentAsString()).get("token").asText());
        }
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder getBuilder(String path) {
            var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api"+path);
            if (session != null) request.session(session);
            if (cookie != null) request.cookie(cookie);
            return request;
        }
        JsonNode get(String path, int status) throws Exception {
            return result(mvc.perform(getBuilder(path)).andReturn(),status);
        }
        JsonNode post(String path, Object body, int status) throws Exception { return write(HttpMethod.POST,path,body,status); }
        JsonNode put(String path, Object body, int status) throws Exception { return write(HttpMethod.PUT,path,body,status); }
        JsonNode delete(String path, int status) throws Exception { return write(HttpMethod.DELETE,path,null,status); }
        JsonNode write(HttpMethod method, String path, Object body, int status) throws Exception {
            var req = request(method, "/api"+path).contentType(MediaType.APPLICATION_JSON).cookie(cookie)
                .header("X-XSRF-TOKEN",cookie.getValue());
            if (session != null) req.session(session);
            if (body != null) req.content(json.writeValueAsString(body));
            var res = mvc.perform(req).andReturn();
            session = (MockHttpSession) res.getRequest().getSession(false);
            var next = res.getResponse().getCookie("XSRF-TOKEN");
            if (next != null) cookie = next.getMaxAge() == 0 ? null : next;
            return result(res,status);
        }
        JsonNode result(MvcResult response, int status) throws Exception {
            var body = response.getResponse().getContentAsString();
            assertThat(response.getResponse().getStatus()).withFailMessage("%s %s expected %s but got %s: %s",
                response.getRequest().getMethod(),response.getRequest().getRequestURI(),status,response.getResponse().getStatus(),body).isEqualTo(status);
            return body.isBlank() ? null : json.readTree(body);
        }
    }
}
