package com.bandup.aitutor.generation;

import jakarta.validation.Valid;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
class KnowledgeGenerationController {
  private final KnowledgeGenerationService service;

  KnowledgeGenerationController(KnowledgeGenerationService service) {
    this.service = service;
  }

  @PostMapping("/internal/ai/knowledge-generations")
  Map<String, Object> generate(@Valid @RequestBody KnowledgeGenerationService.Request input) {
    return service.generate(input);
  }
}
