package com.bandup.content;

import com.bandup.content.knowledge.PdfTextExtractor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@org.springframework.scheduling.annotation.EnableScheduling
@SpringBootApplication
public class ContentApplication {
  public static void main(String[] args) {
    if (args.length == 3 && args[0].equals("--pdf-extract")) {
      PdfTextExtractor.extract(args[1], args[2]);
      return;
    }
    SpringApplication.run(ContentApplication.class, args);
  }
}
