package com.gym.gym_system;

import org.flywaydb.core.Flyway;

/** One-shot deployment entry. Never starts the web server or enables schema clean. */
public final class DatabaseMigrate {
    private DatabaseMigrate() {}
    public static void main(String[] args) {
        String url=required("FLYWAY_URL");
        if(!url.startsWith("jdbc:postgresql:")) throw new IllegalArgumentException("Migrations require PostgreSQL.");
        Flyway.configure(DatabaseMigrate.class.getClassLoader())
            .dataSource(url,required("FLYWAY_USER"),required("FLYWAY_PASSWORD"))
            .locations("classpath:db/migration")
            .cleanDisabled(true)
            .validateOnMigrate(true)
            .baselineOnMigrate(false)
            .connectRetries(15)
            .load().migrate();
    }
    private static String required(String key) {
        String value=System.getenv(key);
        if(value==null||value.isBlank()) throw new IllegalStateException("Deployment requires "+key);
        return value;
    }
}
