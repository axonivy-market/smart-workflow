# Provider Capabilities

What each provider can and cannot do. This page is the single source of truth for these facts — other pages link here rather than restating them.

> **Important:** This table is curated knowledge, not an enforced contract. Smart Workflow builds image and PDF content unconditionally — no provider declares a vision or PDF capability and nothing is checked before the request is sent. An unsupported combination therefore fails **at the provider**, with the provider's own error message, not locally. When contributing a provider, keep this table honest; it is the only place users can find out.

## At a glance

| Provider | Category | PNG / JPEG | PDF | Structured output | Embedding |
| --- | --- | :---: | :---: | :---: | :---: |
| **OpenAI** | Direct cloud API | ✓ | ✓ | ✓ | ✓ |
| **Azure OpenAI** | Managed platform | ✓ | ✓ | ✓ | — |
| **Gemini** | Direct cloud API | ✓ | ✓ | — | — |
| **Anthropic** | Direct cloud API | ✓ | ✓ | ✓ | — |
| **xAI** | Direct cloud API | ✓ | — | ✓ | — |
| **DocuWare** | Direct cloud API | — | — | ✓ | — |
| **Ollama** | Self-hosted | ✓ | — | ✓ *(not with tools)* | ✓ |

## Models

Where a provider defines a `DefaultModel` enum in `variables.yaml`, its values are listed below. A name outside the enum is not rejected, but compatibility is not guaranteed.

| Provider | Models |
| --- | --- |
| **OpenAI** | `gpt-6.3-astra`, `gpt-6.2-sol`, `gpt-6.2-astra`, `gpt-6.1-terra`, `gpt-6.1-sol`, `gpt-6-luna`, `gpt-6-sol`, `gpt-6-astra`, `gpt-5.6-sol`, `gpt-5.6-terra`, `gpt-5.6-luna`, `gpt-5.5`, `gpt-5.4`, `gpt-5.2`. Deprecated: `gpt-5.1` until 1 April 2027; `gpt-4.1`, `gpt-4.1-mini`, `gpt-4o` and `gpt-4o-mini` until 14 January 2027 |
| **Azure OpenAI** | Any deployment in your resource; capability follows the deployment's underlying model, not its name |
| **Gemini** | `gemini-2.5-pro`, `gemini-2.5-flash`, `gemini-2.0-flash`, `gemini-2.0-flash-exp`, `gemini-1.5-pro`, `gemini-1.5-flash` |
| **Anthropic** | `claude-opus-4-6`, `claude-sonnet-4-6`, `claude-opus-4-5`, `claude-sonnet-4-5`, `claude-haiku-4-5`, `claude-opus-4-1`, `claude-opus-4-0`, `claude-sonnet-4-0` |
| **xAI** | `grok-4-1-fast`, `grok-4.3`, `grok-4.5`, `grok-4.6`, `grok-4.7`, `grok-4.20-reasoning`, `grok-4.20-non-reasoning` |
| **DocuWare** | `Aura` (default and only model) |
| **Ollama** | Any model pulled in your instance (`llama3.2`, `gemma3:27b`, `qwen3:30b`, `llava`, …) |

Embedding models: OpenAI offers `text-embedding-3-small`, `text-embedding-3-large` and `text-embedding-ada-002`; on Ollama, pull a dedicated embedding model such as `nomic-embed-text` or `mxbai-embed-large`.

## File extraction

Supported input formats are PNG, JPG, JPEG and PDF. See [File Extraction](../file-extraction.md) for how to pass a file to an agent.

**Azure OpenAI** — capability depends on the underlying model of your deployment, not the deployment name. Make sure the deployment uses a vision-capable model.

**xAI** — PDFs are not supported by the xAI API. Convert them to images before passing them to Smart Workflow.

**DocuWare** — text input only. Image and PDF input are rejected.

**Anthropic** — images and PDFs can be sent by URL or base64, both supporting text extraction and visual understanding of charts, diagrams and layouts.

**Ollama** — image support needs a vision-capable model pulled first (`ollama pull llava`); text-only models reject image input. PDFs are not supported — convert them to images.

### Payload size

File content is base64-encoded before being sent. Smart Workflow enforces **no size cap of its own**, so the provider's own request limit is the only bound — and it is the provider that rejects an oversized request. Keep files within the limits published by your provider; base64 adds roughly one third to the raw byte count.

## Structured output

How each provider constrains the response to a schema. See [Agent Setup](../agent-setup.md#structured-output) for how to request it.

| Provider | Supported | Mechanism |
| --- | :---: | --- |
| **OpenAI** | ✓ | `responseFormat("json_schema")` |
| **Azure OpenAI** | ✓ | `RESPONSE_FORMAT_JSON_SCHEMA` + `strictJsonSchema` |
| **Anthropic** | ✓ | `RESPONSE_FORMAT_JSON_SCHEMA` |
| **xAI** | ✓ | `RESPONSE_FORMAT_JSON_SCHEMA` + `strictJsonSchema` |
| **DocuWare** | ✓ | Aura JSON schema without tools. With tools, LangChain4j requests JSON in the prompt. |
| **Ollama** | ✓ *(not with tools)* | Schema applied only when the agent has no tools |
| **Gemini** | — | Unsupported; logs an error and continues |

Two of these differ in ways that change how you design a process:

**Gemini** — no structured output at all. Requesting it does not fail: Smart Workflow logs an error, builds the model without the schema capability, and falls back to asking for the shape in the prompt and parsing the reply. Treat it as best-effort, and prefer plain text output on Gemini.

**Ollama** — the schema is dropped as soon as an agent has tools, because the two cannot go in the same request. It is dropped **silently**, so an agent configured with both gets its tools and unconstrained text. Split the work across two agents if you need both.

**Anthropic** — the capability is applied for every model in the list above, including the 4.0 generation. Smart Workflow imposes no version gate; newer models are simply more reliable at producing schema-valid output.

## Reasoning effort

What each provider receives for the `Reasoning effort` of an agent. See [Agent Setup](../agent-setup.md#model) for how to set it. If it is empty, nothing is sent and the model's own default applies.

| Provider | Setting | `None` | `Low` | `Medium` | `High` |
| --- | --- | --- | --- | --- | --- |
| **OpenAI** | `reasoning_effort` | `none` | `low` | `medium` | `high` |
| **xAI** | `reasoning_effort` | `none` | `low` | `medium` | `high` |
| **Gemini** 2.5 | `thinkingBudget` | 0 | 1024 | 8192 | 24576 |
| **Ollama** | `think` | `false` | `true` | `true` | `true` |

- **Models that cannot stop reasoning** — such as `gpt-6.2-sol`, `gemini-2.5-pro` or `grok-4.5` — use their lowest effort for `None`. A warning is logged.
- **Models that do not take the setting** ignore it. A warning is logged.
- Except for Ollama, **unknown models** get it like the latest known models, with `None` sent as `Low`. A warning is logged.

Reasoning changes other settings of the same request:

**OpenAI** — `Temperature` is sent to models without reasoning, and to reasoning models only with reasoning effort `None`. Without a reasoning effort, a reasoning model uses its own default: `medium` for `gpt-6-luna`. Smart Workflow uses the Responses API, so agents with tools work with every reasoning effort.

**Ollama** — you can pull any model, so `think` is sent for every model. A model that cannot think fails with `does not support thinking`. Leave the setting empty for it. `gpt-oss` always thinks and ignores the setting, because Ollama accepts only the levels `low`, `medium` and `high` for it.

## Embedding

Embedding support matters only for [RAG](../rag.md), where `AI.RAG.EmbeddingModel.Provider` accepts only a provider whose Embedding column is ticked — currently **OpenAI** and **Ollama**.

## See also

- [Model Providers](../providers.md) — choosing and configuring a provider
- [Variables](variables.md) — every `AI.*` setting
- [Adding a model provider](https://github.com/axonivy-market/smart-workflow/blob/master/doc/dev/EXTENDING.md#adding-a-model-provider) — adding a provider, and keeping this page current
