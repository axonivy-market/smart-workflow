package com.axonivy.utils.smart.workflow.guardrails.circuitbreaker;

import dev.langchain4j.exception.NonRetriableException;

public class CircuitBreakerOpenException extends NonRetriableException {

  private static final long serialVersionUID = 1L;

  public CircuitBreakerOpenException(String reason) {
    super(reason);
  }
}
