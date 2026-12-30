package com.axonivy.utils.smart.workflow.components.chatbot.utils;

import jakarta.el.ELContext;
import jakarta.el.PropertyNotWritableException;
import jakarta.el.ValueExpression;

public final class ValueExpressionUtils {

  private ValueExpressionUtils() {
  }

  public static Class<?> findWritableType(ELContext context, ValueExpression expression) {
    Class<?> type = expression.getType(context);
    if (type == null) {
      throw new PropertyNotWritableException("The property has no setter");
    }
    return type;
  }
}
