package com.bandup.aitutor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class AiTutorApplication {
  public static void main(String[] args) {
    SpringApplication.run(AiTutorApplication.class, args);
  }
}
