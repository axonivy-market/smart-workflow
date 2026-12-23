package com.axonivy.utils.ai.mock;

import java.util.function.BiFunction;
import java.util.function.Function;

import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.annotation.security.PermitAll;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.Encoded;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Path(MockOpenAI.PATH_SUFFIX)
@PermitAll // allow unauthenticated calls
@Hidden // do not show me on swagger-ui or openapi3 resources.
@SuppressWarnings("all")
public class MockOpenAI {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  public static final String PATH_SUFFIX = "aiMock";

  private static volatile Function<JsonNode, Response> CHAT =
      request -> Response.ok().entity("not implemented!").build();
  private static volatile BiFunction<HttpHeaders, String, Response> HTTP =
      (_, _) -> Response.ok().entity("not implemented!").build();

  public static void defineChat(Function<JsonNode, Response> chat) {
    MockOpenAI.CHAT = chat;
  }

  public static void defineHttp(BiFunction<HttpHeaders, String, Response> http) {
    MockOpenAI.HTTP = http;
  }

  public static String echoBaseUrl() {
    return OpenAiTestClient.localMockApiUrl("echo");
  }

  @POST
  @Path("{test}/chat/completions")
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  public Response chat(JsonNode request, @PathParam("test") String test) {
    return CHAT.apply(request);
  }

  @POST
  @Path("http")
  public Response http(@Context HttpHeaders headers, String body) {
    return HTTP.apply(headers, body);
  }

  @GET
  @Path("echo/{path: .+}")
  @Produces(MediaType.TEXT_PLAIN)
  public String echoGet(@Encoded @PathParam("path") String path, @Context UriInfo uriInfo) {
    return echoPathAndQuery(path, uriInfo);
  }

  @POST
  @Path("echo/{path: .+}")
  @Produces(MediaType.TEXT_PLAIN)
  public String echoPost(@Encoded @PathParam("path") String path, @Context UriInfo uriInfo) {
    return echoPathAndQuery(path, uriInfo);
  }

  private static String echoPathAndQuery(String path, UriInfo uriInfo) {
    String query = uriInfo.getRequestUri().getRawQuery();
    return "/" + path + (query == null ? "" : "?" + query);
  }

  public static JsonNode json(String raw) {
    try {
      return MAPPER.readTree(raw);
    } catch (Exception ex) {
      throw new RuntimeException("Failed to parse JSON from string: " + raw, ex);
    }
  }
}
