package com.jobos;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class JobOsApplication {

    public static void main(String[] args) {
        SpringApplication.run(JobOsApplication.class, args);
    }
}
