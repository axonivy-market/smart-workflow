package com.axonivy.utils.smart.workflow.program.internal;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

public record AgentSchema(
    @JsonPropertyDescription("system prompt for the agent") String system, // macro
    @JsonProperty(required = true) @JsonPropertyDescription("user prompt for the agent") String query, // macro

    String provider, // enum (rt-eval)
    String model,
    String temperature,
    Integer maxOutputTokens,

    List<String> inputGuardrails,
    List<String> outputGuardrails,

    List<String> tools,
    String toolsDynamic, // script

    String resultMapping, // script
    String resultType // script
) {
}