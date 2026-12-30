package com.axonivy.utils.smart.workflow.components.chatbot.mock;

import com.axonivy.utils.ai.Invoice;

import jakarta.el.ELContext;
import jakarta.el.ELManager;
import jakarta.el.ValueExpression;

public class InvoiceForm {

  private final ELManager el = new ELManager();
  private Invoice invoice;

  public InvoiceForm() {
    el.defineBean("form", this);
  }

  public ELContext elContext() {
    return el.getELContext();
  }

  public ValueExpression expression(String property) {
    return ELManager.getExpressionFactory()
        .createValueExpression(elContext(), "#{form." + property + "}", Object.class);
  }

  public Invoice getInvoice() {
    return invoice;
  }

  public void setInvoice(Invoice invoice) {
    this.invoice = invoice;
  }

  public Invoice getReadOnlyInvoice() {
    return invoice;
  }
}
