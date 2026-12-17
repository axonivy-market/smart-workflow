# Migration

What to change in your application when you upgrade Smart Workflow.

## 14.0.0 to 14.0.1

### OpenAI provider

- **Removed models.** OpenAI has shut down many of its older models, so the OpenAI provider no longer offers them. Agents and variables that still name a shut-down model fail. Replace it in `AI.Providers.OpenAI.DefaultModel`, `AI.Guardrails.PromptInjection.Classifier.Model` and the **Model** field of every agent.

  | Shut-down model | Use instead |
  | --- | --- |
  | `gpt-5-nano` | `gpt-6-luna` |
  | `gpt-4.1-nano` | `gpt-5.6-luna` |
  | `gpt-5-mini` | `gpt-6.1-terra` |
  | `gpt-5`, `gpt-5-pro`, `o3` | `gpt-6.2-sol` |
  | `gpt-4`, `gpt-4-turbo`, `o1`, `o3-mini` | `gpt-5.6-sol` |
  | `gpt-3.5-turbo`, `o4-mini` | `gpt-5.6-terra` |

  `gpt-4o`, `gpt-4o-mini`, `gpt-4.1` and `gpt-4.1-mini` still work until OpenAI shuts them down on 14 January 2027, and `gpt-5.1` until 1 April 2027. Move them to `gpt-6-luna` and `gpt-6.2-sol` before then.

- **Default model.** Since 14.0.1, the OpenAI provider uses `gpt-6-luna` as its default model instead of `gpt-4.1-mini`, as OpenAI recommends.

- **Reasoning effort.** The new models all reason. Unless an agent sets a reasoning effort, the model reasons at its own default and no temperature is sent. For a fast answer that uses the agent's temperature, set the reasoning effort to `None`. See [Reasoning effort](reference/capabilities.md#reasoning-effort).

- **`AI.Providers.OpenAI.BaseUrl`.** The OpenAI provider now calls OpenAI's Responses API. If you set your own endpoint, it must serve `/responses`.
