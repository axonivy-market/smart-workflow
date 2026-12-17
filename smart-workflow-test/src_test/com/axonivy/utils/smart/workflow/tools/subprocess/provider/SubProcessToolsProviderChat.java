package com.axonivy.utils.smart.workflow.tools.subprocess.provider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.apache.commons.io.IOUtils;

import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

class SubProcessToolsProviderChat {

  static Response toolTest(JsonNode request) {
    var input = (ArrayNode) request.get("input");
    if (input.size() >= 1) {
      var current = input.get(input.size() - 1);

      if (current.toString().contains("Who am I?")) {
        return Response.ok().entity(load("response1.json")).build();
      }
      if (current.toString().contains("function_call_output")) {
        return Response.ok().entity(load("response2.json")).build();
      }

      if (input.size() == 1 && current.get("content").get(0).get("text").stringValue()
          .equals("Help me, my computer is beeping, it started after opening AxonIvy Portal.")) {
        return Response.ok().entity(load("response3.json")).build();
      }
      if (input.size() == 2 && current.get("content").get(0).get("text").stringValue()
          .equals("Computer is beeping after opening AxonIvy Portal.")) {
        return Response.ok().entity(load("response4.json")).build();
      }
      if (current.toString().contains("function_call_output")) {
        return Response.ok().entity(load("response5.json")).build();
      }
    }
    return Response.status(404).build();
  }

  private static String load(String json) {
    try (var is = SubProcessToolsProviderChat.class.getResourceAsStream(json)) {
      if (is == null) {
        throw new RuntimeException("The json file '" + json + "' does not exist.");
      }
      return IOUtils.toString(is, StandardCharsets.UTF_8);
    } catch (IOException ex) {
      throw new RuntimeException("Failed to read json " + json, ex);
    }
  }
}
