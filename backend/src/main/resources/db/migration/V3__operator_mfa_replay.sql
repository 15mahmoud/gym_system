CREATE TABLE orbit_operator_totp (
 id INTEGER PRIMARY KEY CHECK (id = 1),
 last_step BIGINT NOT NULL
);
INSERT INTO orbit_operator_totp(id, last_step) VALUES (1, -1);
