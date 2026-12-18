package com.gym.gym_system;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.*;

@Configuration
class MemberPortalSecurity {
    @Bean MemberContexts memberContexts(){return new MemberContexts();}
    static class MemberContexts {
        final HttpSessionSecurityContextRepository delegate=new HttpSessionSecurityContextRepository();
        MemberContexts(){delegate.setSpringSecurityContextKey("ORBIT_MEMBER_CONTEXT");}
    }
    @Bean @Order(2)
    SecurityFilterChain memberChain(HttpSecurity http,MemberContexts ctx,CookieCsrfTokenRepository csrf,ObjectMapper json)throws Exception{
        return http.securityMatcher("/api/member/**")
            .securityContext(s->s.securityContextRepository(ctx.delegate))
            .requestCache(s->s.disable()).formLogin(s->s.disable()).httpBasic(s->s.disable()).logout(s->s.disable())
            .csrf(s->s.csrfTokenRepository(csrf).csrfTokenRequestHandler(new GymSecurity.AngularCsrfHandler()))
            .authorizeHttpRequests(s->s.requestMatchers(HttpMethod.GET,"/api/member/gyms/*").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/member/gyms/*/auth/start","/api/member/gyms/*/auth/verify",
                "/api/member/gyms/*/auth/register","/api/member/gyms/*/auth/login","/api/member/gyms/*/auth/recover").permitAll()
                .anyRequest().hasRole("PORTAL_MEMBER"))
            .exceptionHandling(s->s.authenticationEntryPoint((q,r,e)->GymSecurity.error(json,r,401,"UNAUTHENTICATED","Sign in to your member account to continue."))
                .accessDeniedHandler((q,r,e)->GymSecurity.error(json,r,403,e instanceof CsrfException?"CSRF":"FORBIDDEN","This request is not permitted."))).build();
    }
}
