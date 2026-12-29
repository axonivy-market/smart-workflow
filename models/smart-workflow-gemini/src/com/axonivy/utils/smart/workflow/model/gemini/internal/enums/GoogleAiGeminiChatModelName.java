package com.axonivy.utils.smart.workflow.model.gemini.internal.enums;

public enum GoogleAiGeminiChatModelName {
  // Gemini 4.x Models
  GEMINI_HELIUM("gemini-helium"),
  GEMINI_4_NEON("gemini-4-neon"),
  GEMINI_4_HYDROGEN("gemini-4-hydrogen"),
  GEMINI_4_CARBON("gemini-4-carbon"),

  // Gemini 3.x Models
  GEMINI_3_8_FLASH_TTS("gemini-3.8-flash-tts"),
  GEMINI_3_8_FLASH_LITE_TTS("gemini-3.8-flash-lite-tts"),
  GEMINI_3_8_FLASH("gemini-3.8-flash"),
  GEMINI_3_6_FLASH("gemini-3.6-flash"),
  GEMINI_3_5_FLASH_LITE("gemini-3.5-flash-lite");

  private final String name;

  GoogleAiGeminiChatModelName(String name) {
    this.name = name;
  }

  public String getName() {
    return name;
  }

  @Override
  public String toString() {
    return name;
  }
}
