package com.axonivy.utils.smart.workflow.model.aura.internal;

import org.apache.commons.lang3.StringUtils;

import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import ch.ivyteam.ivy.environment.Ivy;
import jakarta.ws.rs.client.WebTarget;

public class AuraServiceConnector {

  private static final String AURA_INFERENCE_CLIENT = "auraInferenceEndpoint";

  public interface DocuWareConf {
    String PREFIX = "AI.Providers.DocuWare.";
    String ORG_ID = PREFIX + "OrgId";
    String HOST = PREFIX + "Host";
    String APP_ID = PREFIX + "AppId";
  }

  public static AuraChatModel buildAuraModel(ModelOptions options) {
    requireConfigured(DocuWareConf.ORG_ID);
    requireConfigured(DocuWareConf.HOST);
    requireConfigured(DocuWareConf.APP_ID);
    var target = Ivy.rest().client(AURA_INFERENCE_CLIENT)
        .resolveTemplate("host", Ivy.var().get(DocuWareConf.HOST))
        .resolveTemplate("orgId", Ivy.var().get(DocuWareConf.ORG_ID));
    return buildAuraModel(options, target);
  }

  static AuraChatModel buildAuraModel(ModelOptions options, WebTarget target) {
    return new AuraChatModel(options, target);
  }

  private static void requireConfigured(String variable) {
    if (StringUtils.isBlank(Ivy.var().get(variable))) {
      throw new IllegalArgumentException("Configure " + variable + " before calling Aura");
    }
  }
}
