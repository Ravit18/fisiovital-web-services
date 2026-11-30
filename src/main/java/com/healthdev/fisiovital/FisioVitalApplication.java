package com.healthdev.fisiovital;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.TimeZone;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
public class FisioVitalApplication {

    /** Citas, horarios y la regla de las 24 horas usan la hora de Lima; el servidor en la nube corre en UTC. */
    static final String TIME_ZONE = "America/Lima";

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone(TIME_ZONE));
        SpringApplication.run(FisioVitalApplication.class, args);
    }
}
