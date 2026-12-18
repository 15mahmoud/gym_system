package com.gym.gym_system;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Readiness for traffic switching; never leaks configuration, tenants or DB diagnostics. */
@RestController
class ReadinessController {
    private final JdbcTemplate jdbc;
    ReadinessController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @GetMapping("/healthz")
    ResponseEntity<Void> readiness() {
        try {
            if (Integer.valueOf(1).equals(jdbc.queryForObject("SELECT 1", Integer.class))) {
                return ResponseEntity.ok().build();
            }
        } catch (DataAccessException unavailable) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
