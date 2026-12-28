package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal;

import java.util.List;

public interface Scanner {

  Scan scan(String text, List<Span> claimed, boolean topLevel);

  record Span(int start, int end) {}

  record Value(int start, int end, Escaping decoding, Escaping encoding) {}

  record Scan(List<Span> covered, List<Value> values) {}
}
