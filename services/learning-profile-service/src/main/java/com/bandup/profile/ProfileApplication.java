package com.bandup.profile;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@org.springframework.scheduling.annotation.EnableScheduling
@SpringBootApplication
public class ProfileApplication {
  public static void main(String[] args) {
    SpringApplication.run(ProfileApplication.class, args);
  }
}
