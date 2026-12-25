package com.axonivy.utils.smart.workflow.components.chatbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractedData;

class TestExtractedData {

  public static class Invoice {
    private final String number;
    private final String customer;
    private final List<String> items;
    private final Double total;

    Invoice(String number, String customer, List<String> items, Double total) {
      this.number = number;
      this.customer = customer;
      this.items = items;
      this.total = total;
    }

    public String getNumber() {
      return number;
    }

    public String getCustomer() {
      return customer;
    }

    public List<String> getItems() {
      return items;
    }

    public Double getTotal() {
      return total;
    }
  }

  @Test
  void toDisplayJson_isIndentedWithoutEmptyValues() {
    var invoice = new Invoice("INV-1", null, List.of(), 0.0);

    assertThat(ExtractedData.toDisplayJson(invoice))
        .contains("\"number\" : \"INV-1\"")
        .contains("\"total\" : 0.0")
        .contains("\n")
        .doesNotContain("customer")
        .doesNotContain("items");
  }

  @Test
  void toDisplayJson_ofNothing() {
    assertThat(ExtractedData.toDisplayJson(null)).isEqualTo("null");
  }

  @Test
  void toDisplayJson_ofLongData_isCut() {
    var invoice = new Invoice("INV-1", "x".repeat(60_000), List.of(), null);

    assertThat(ExtractedData.toDisplayJson(invoice)).hasSize(50_003).endsWith("...");
  }
}
