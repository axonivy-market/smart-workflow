package com.axonivy.utils.smart.workflow.demo.extraction.bean;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.faces.component.UIComponent;
import jakarta.faces.context.FacesContext;
import jakarta.faces.convert.Converter;
import jakarta.inject.Named;

/** Lets a p:datePicker with pattern yyyy-MM-dd edit a date that is stored as text. */
@Named
@ApplicationScoped
public class IsoDateTextConverter implements Converter<String> {

  @Override
  public String getAsObject(FacesContext context, UIComponent component, String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }

  @Override
  public String getAsString(FacesContext context, UIComponent component, String value) {
    return value == null ? "" : value;
  }
}
