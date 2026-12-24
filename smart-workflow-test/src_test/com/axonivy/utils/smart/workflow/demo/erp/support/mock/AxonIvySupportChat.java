package com.axonivy.utils.smart.workflow.demo.erp.support.mock;

import ch.ivyteam.test.resource.ResourceResponder;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

public class AxonIvySupportChat {

  private final ResourceResponder responder = new ResourceResponder(AxonIvySupportChat.class);

  public Response agentResponse(JsonNode request) {
    var input = (ArrayNode) request.get("input");
    if (input.size() <= 2) {
      return responder.send("agentResponse.json");
    }
    return responder.send("agentFinalResponse.json");
  }

  public Response toolResponse(JsonNode request) {
    var input = (ArrayNode) request.get("input");
    if (input.size() <= 2) {
      return responder.send("toolResponse1.json");
    }
    if (input.size() <= 4) {
      return responder.send("toolResponse2.json");
    }
    return responder.send("toolResponse3.json");
  }
}
