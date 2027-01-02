package com.axonivy.utils.smart.workflow.components.chatbot.mock;

import java.util.HashMap;
import java.util.Map;

import com.axonivy.utils.smart.workflow.components.chatbot.bean.ChatbotBean;

import jakarta.el.ELContext;

public class RecordingChatbotBean extends ChatbotBean {
  private static final long serialVersionUID = 1L;

  private final transient Map<String, Object> clientParams = new HashMap<>();
  private final transient InvoiceForm form = new InvoiceForm();

  public Map<String, Object> clientParams() {
    return clientParams;
  }

  public InvoiceForm form() {
    return form;
  }

  @Override
  protected void reportToClient(String clientParam, Object value) {
    clientParams.put(clientParam, value);
  }

  @Override
  protected ELContext elContext() {
    return form.elContext();
  }
}
