package com.rfiportal;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class RfiPortalApplication {

    public static void main(String[] args) {
        SpringApplication.run(RfiPortalApplication.class, args);
    }
}
