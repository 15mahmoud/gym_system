package com.gym.gym_system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Node-local throttled challenge store. No OTPs or provider credentials in logs or in the database. */
@Service
class MemberSms {
    private static final Duration TTL=Duration.ofMinutes(5);
    private static final SecureRandom RANDOM=new SecureRandom();
    private final Clock clock;
    private final boolean local;
    private final VerifyProvider provider;
    private final Map<String,Attempt> attempts=new HashMap<>();
    private final Map<String,Bucket> rate=new HashMap<>();
    record Started(String challengeId, int expiresInSeconds, String demoCode) {}
    record Proof(long gymId,String slug,String phone,String browser) {}
    private static final class Bucket { int count; Instant expires; }
    private static final class Attempt {
        Proof proof; Instant expires; byte[] localDigest; String providerSid; int failures; boolean busy;
    }

    MemberSms(Clock clock,ObjectMapper mapper,
              @Value("${gym.demo:false}") boolean demo,
              @Value("${server.address:127.0.0.1}") String address,
              @Value("${gym.member.demo-sms:false}") boolean demoSms,
              @Value("${gym.member.twilio.account:}") String account,
              @Value("${gym.member.twilio.token:}") String token,
              @Value("${gym.member.twilio.service:}") String service) {
        this.clock=clock;
        local=demo && demoSms && List.of("127.0.0.1","::1","localhost").contains(address);
        provider=account.matches("AC[0-9a-fA-F]{32}") && service.matches("VA[0-9a-fA-F]{32}") && !token.isBlank()
            ? new VerifyProvider(mapper,account,token,service) : null;
    }

    boolean available(boolean requesterLocal) { return local ? requesterLocal : provider!=null; }

    Started begin(Proof proof,String remote,boolean requesterLocal) {
        if(!local && provider==null) throw unavailable();
        if(local && !requesterLocal) throw unavailable();
        String raw=local ? String.format(Locale.ROOT,"%06d",RANDOM.nextInt(1_000_000)) : null;
        String id=UUID.randomUUID().toString();
        Attempt a=new Attempt(); a.proof=proof; a.expires=clock.instant().plus(TTL);
        if(raw!=null) a.localDigest=digest(id,raw);
        synchronized(this) {
            Instant now=clock.instant(); purge(now);
            if(attempts.size()>=3_000 || rate.size()>=10_000) throw limited();
            // Phone limit is global to prevent multiplying messages across tenants.
            count("send-phone:"+proof.phone,3,Duration.ofMinutes(15),now);
            count("send-ip:"+remote,12,Duration.ofMinutes(15),now);
            for (var entry:attempts.values())
                if(entry.proof.phone.equals(proof.phone) && (entry.busy || entry.expires.minus(TTL).plusSeconds(30).isAfter(now))) throw limited();
            attempts.entrySet().removeIf(e->e.getValue().proof.phone.equals(proof.phone));
            attempts.put(id,a);
        }
        if(!local) {
            try {
                String sid=provider.begin(proof.phone);
                synchronized(this){a.providerSid=sid;}
            } catch(ApiProblem ex) { synchronized(this){attempts.remove(id);} throw ex; }
        }
        return new Started(id,(int)TTL.toSeconds(),raw);
    }

    Proof verify(String id,String code,String slug,String browser,String remote,boolean requesterLocal) {
        if(local && !requesterLocal) throw unavailable();
        Attempt a;
        synchronized(this) {
            Instant now=clock.instant(); purge(now);
            if(rate.size()>=10_000) throw limited();
            count("check-ip:"+remote,35,Duration.ofMinutes(15),now);
            a=attempts.get(id);
            if(a==null || !a.proof.slug.equals(slug) || !a.proof.browser.equals(browser) || a.busy || a.failures>=5 || (!local && a.providerSid==null)) throw badCode();
            a.failures++; a.busy=true;
        }
        boolean ok=false;
        try {
            ok=local ? MessageDigest.isEqual(a.localDigest,digest(id,code)) : provider.approve(a.providerSid,code);
        } finally {
            synchronized(this) {
                a.busy=false;
                if(ok || a.failures>=5) attempts.remove(id,a);
            }
        }
        if(!ok || !clock.instant().isBefore(a.expires)) throw badCode();
        return a.proof;
    }
    private void purge(Instant now) {
        attempts.entrySet().removeIf(e->!e.getValue().expires.isAfter(now) && !e.getValue().busy);
        rate.entrySet().removeIf(e->!e.getValue().expires.isAfter(now));
    }
    private void count(String key,int max,Duration window,Instant now) {
        var b=rate.computeIfAbsent(key,k->{var x=new Bucket(); x.expires=now.plus(window); return x;});
        if(b.count>=max) throw limited();
        b.count++;
    }
    private static byte[] digest(String id,String code) {
        try { return MessageDigest.getInstance("SHA-256").digest((id+":"+code).getBytes(StandardCharsets.UTF_8)); }
        catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static ApiProblem limited() { return new ApiProblem(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMITED","Wait before requesting or checking another code."); }
    private static ApiProblem badCode() { return new ApiProblem(HttpStatus.UNAUTHORIZED,"INVALID_OTP","The verification code is invalid or expired."); }
    private static ApiProblem unavailable() { return new ApiProblem(HttpStatus.SERVICE_UNAVAILABLE,"OTP_UNAVAILABLE","Phone verification is not available."); }

    private static final class VerifyProvider {
        private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER).build();
        private final ObjectMapper mapper;
        private final String auth,base;
        VerifyProvider(ObjectMapper mapper,String account,String token,String service) {
            this.mapper=mapper;
            auth="Basic "+Base64.getEncoder().encodeToString((account+":"+token).getBytes(StandardCharsets.UTF_8));
            base="https://verify.twilio.com/v2/Services/"+service;
        }
        String begin(String phone){
            String sid=post("/Verifications","To="+form(phone)+"&Channel=sms",false).path("sid").asText();
            if(!sid.matches("VE[0-9a-fA-F]{32}")) throw unavailable();
            return sid;
        }
        boolean approve(String sid,String code) {
            var result=post("/VerificationCheck","VerificationSid="+form(sid)+"&Code="+form(code),true);
            return result!=null && "approved".equals(result.path("status").asText());
        }
        private JsonNode post(String endpoint,String data,boolean check) {
            var req=HttpRequest.newBuilder(URI.create(base+endpoint)).timeout(Duration.ofSeconds(8))
                .header("Authorization",auth).header("Content-Type","application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(data)).build();
            try {
                var response=client.send(req,HttpResponse.BodyHandlers.ofString());
                if(response.statusCode()==429) throw limited();
                if(check && (response.statusCode()==400 || response.statusCode()==404)) return null;
                if(response.statusCode()<200 || response.statusCode()>=300) throw unavailable();
                return mapper.readTree(response.body());
            } catch(InterruptedException e) {
                Thread.currentThread().interrupt(); throw unavailable();
            } catch(java.io.IOException e) { throw unavailable(); }
        }
        private static String form(String value){return URLEncoder.encode(value,StandardCharsets.UTF_8);}
    }
}
