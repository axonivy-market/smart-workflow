package com.axonivy.utils.smart.workflow.tools.ntools;

import ch.ivyteam.test.resource.ResourceResponder;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

public class MultiToolChat {

  private final ResourceResponder responder = new ResourceResponder(MultiToolChat.class);

  public Response nTools(JsonNode request) {
    var input = (ArrayNode) request.get("input");
    if (input.size() == 2) {
      return responder.send("nTools_r1.json");
    }
    if (input.size() == 6) {
      return responder.send("nTools_r2.json");
    }
    return Response.status(404).build();
  }

}
