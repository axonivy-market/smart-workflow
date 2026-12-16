# Model Providers

Smart Workflow ships a connector for each supported model provider — you bring the API key, or your own Ollama instance. Choose a provider globally, and override it on any individual agent, without code changes.

Missing your preferred vendor? A provider is an Ivy project you can contribute — see [Adding a model provider](https://github.com/axonivy-market/smart-workflow/blob/master/doc/dev/EXTENDING.md#adding-a-model-provider).

## Supported providers

Smart Workflow connects to a wide range of LLM platforms, so you can use whichever fits your project — and switch later without changing a line of code.

- **Hosted cloud APIs** — `OpenAI`, `Gemini`, `Anthropic`, `xAI` and `DocuWare`.
- **Enterprise platform** — `Azure OpenAI`.
- **Self-hosted** — `Ollama`, running on your own hardware.

Each agent can use a different provider and model, giving you the flexibility to pick the right one for each task — see [Mixing providers in one process](#mixing-providers-in-one-process).

## Capabilities

They differ in what they support, so it is worth a look before you pick one:

| Provider | Category | PNG / JPEG | PDF | Structured output | Embedding |
| --- | --- | :---: | :---: | :---: | :---: |
| **OpenAI** | Direct | ✓ | ✓ | ✓ | ✓ |
| **Azure OpenAI** | Platform | ✓ | ✓ | ✓ | — |
| **Gemini** | Direct | ✓ | ✓ | — | — |
| **Anthropic** | Direct | ✓ | ✓ | ✓ | — |
| **xAI** | Direct | ✓ | — | ✓ | — |
| **DocuWare** | Direct | — | — | ✓ | — |
| **Ollama** | Self-hosted | ✓ | — | ✓ *(not with tools)* | ✓ |

Model lists, the per-provider caveats, and the reasons behind each `—` are in [Provider Capabilities](reference/capabilities.md). Read it before relying on file extraction or structured output: nothing is checked locally, so an unsupported combination fails at the provider with the provider's own error message.

> **Note:** The asterisk on Ollama is worth knowing before you design around it — structured output and tools cannot be used in the same request. [Troubleshooting](troubleshooting.md#the-agent-answered-but-not-as-expected) explains what happens and how to work around it.

## Global configuration

`AI.DefaultProvider` sets the provider for the whole application. Set it in the **Engine Cockpit**, under **Variables**.

```yaml
Variables:
  AI:
    # [enum: OpenAI, AzureOpenAI, Gemini, xAI, DocuWare, Anthropic, Ollama]
    DefaultProvider: "OpenAI"
```

Each provider contributes its own variables under `AI.Providers`, shipped with the corresponding `models/smart-workflow-*` project.

### OpenAI

```yaml
Variables:
  AI:
    Providers:
      OpenAI:
        #[password]
        APIKey: ${decrypt:}
        BaseUrl: ""
        # [enum: gpt-4o, gpt-4.1, gpt-4.1-mini, gpt-4.1-nano, gpt-5]
        DefaultModel: "gpt-4.1-mini"
        # [enum: text-embedding-3-small, text-embedding-3-large, text-embedding-ada-002]
        DefaultEmbeddingModel: ""
```

### Azure OpenAI

The only provider with a nested shape. There is no provider-level `APIKey`; each deployment carries its own key and model.

```yaml
Variables:
  AI:
    Providers:
      AzureOpenAI:
        Endpoint: https://my-openai-resource.openai.azure.com/
        DefaultDeployment: your-deployment-name
        Deployments:
          your-deployment-name:
            Model: gpt-4.1-mini
            #[password]
            APIKey: ${decrypt:}
```

Deployment names become YAML keys, so use kebab-case — lowercase letters, digits and hyphens, not starting with a digit.

### Gemini

```yaml
Variables:
  AI:
    Providers:
      Gemini:
        #[password]
        APIKey: ${decrypt:}
        BaseUrl: ""
        # [enum: gemini-2.5-pro, gemini-2.5-flash, gemini-2.0-flash-exp, gemini-2.0-flash, gemini-1.5-flash, gemini-1.5-pro]
        DefaultModel: "gemini-2.5-flash"
```

### Anthropic

```yaml
Variables:
  AI:
    Providers:
      Anthropic:
        #[password]
        APIKey: ${decrypt:}
        BaseUrl: ""
        # [enum: claude-opus-4-6, claude-sonnet-4-6, claude-opus-4-5, claude-sonnet-4-5, claude-haiku-4-5, claude-opus-4-1, claude-opus-4-0, claude-sonnet-4-0]
        DefaultModel: "claude-haiku-4-5"
```

### xAI

```yaml
Variables:
  AI:
    Providers:
      xAI:
        #[password]
        APIKey: ${decrypt:}
        BaseUrl: ""
        # [enum: grok-4-1-fast, grok-4-1-mini, grok-4-1-large, grok-4-1-max, grok-4-1-mini-code, grok-4-1-large-code, grok-4-1-max-code]
        DefaultModel: "grok-4-1-fast"
```

### DocuWare

Install `smart-workflow-docuware` and select provider `DocuWare` globally or on an agent. Select model `Aura` or leave the model blank to use it by default. Configure `AI.Providers.DocuWare` using the field descriptions in [`variables.yaml`](../../models/smart-workflow-docuware/config/variables.yaml).

```yaml
Variables:
  AI:
    Providers:
      DocuWare:
        OrgId: "your-organization-id"
        Host: "your-tenant.docuware.cloud"
        AppId: "your-oauth-client-id"
```

The connector calls the DocuWare Aura inference API directly (`/api/v1/{orgId}/inference`). It accepts text inputs and supports synchronous text and [JSON-schema output](agent-setup.md#structured-output). The connector does not implement tools, streaming or queued replies (HTTP 202). See [Provider Capabilities](reference/capabilities.md).

**Authorize, then run the agent in the same Ivy session.** Register `<your engine URL>/oauth2/callback` as a redirect URI for the OAuth application configured in `AppId`. The agent can reuse authorization but cannot start browser sign-in itself.

1. Start the process in a browser. Put a native **REST Client Call** before the agent, using client `auraInferenceEndpoint`, method `POST` and a small JSON text inference request. If sign-in is needed, this step redirects to DocuWare and resumes after the callback.
2. Continue to the **Ivy Agent** with provider `DocuWare`, model `Aura` and no tools. Map the text result to your process data.

The [`TestAuraInference` process](../../smart-workflow-test/process/aura/TestAuraInference.p.json) shows both steps and maps the agent’s answer to `result`. To verify the flow, run `start` in a fresh browser session, complete the sign-in, and inspect `result` in the Designer debugger. Both steps call inference, so the example sends two requests. To try typed output, run `structuredOutput` in the same authorized session and inspect `person` for the first and last names `Ada` and `Lovelace`.

### Ollama

No API key, since the instance is yours.

```yaml
Variables:
  AI:
    Providers:
      Ollama:
        BaseUrl: http://localhost:11434
        DefaultModel: "llama3.2"
        # E.g. nomic-embed-text, mxbai-embed-large
        DefaultEmbeddingModel: ""
        # Local Ollama on CPU can need minutes for large models or cold starts.
        TimeoutSeconds: "300"
```

### Handling API keys

Always enter API keys in the **Engine Cockpit**, under **Variables** — for example `AI.Providers.OpenAI.APIKey`. The Cockpit encrypts the value as you save it, so the key is never stored in plain text.

Do not open `variables.yaml` in a text editor to set a key. A key typed there stays readable and ends up in source control. The file ships with the `${decrypt:}` placeholder, and that is what should stay in it.

> **Note:** Keys are read on each agent call, so a key you add or rotate in the Cockpit takes effect on the next call, with no restart.

## Setting a provider and model for one agent

Every `AgenticProcessCall` element has a **Model** group with two fields. By default an agent uses the application's provider and that provider's default model, so both can stay empty — set them when one agent needs something different.

**`Provider`** selects which model provider this agent calls. Leave it empty to use `AI.DefaultProvider`; set it when one agent needs something the others do not, such as a self-hosted model for a step handling sensitive data. Selecting a provider here overrides the default for that agent only. If the provider cannot be found — most often because its connector project is not installed — the agent call fails with `Unknown model provider <name>`.

**`Model`** selects which of that provider's models to use. Leave it empty for the provider's `DefaultModel`. This is a script field, so the value must be quoted: `"gpt-4o"` — a bare `gpt-4o` will not compile. Being a script field also means the model can be computed at runtime, for example `in.selectedModel`.

## Mixing providers in one process

Since the choice is per element, a single process can route each step to whatever fits it. A three-step invoice flow might use:

| Step | Provider / Model | Why |
| --- | --- | --- |
| Extract invoice fields | `OpenAI` / `"gpt-4o"` | Structured extraction of several typed fields. Accuracy matters most here — an error corrupts everything downstream, and this is the step that meets unusual date formats and missing values. |
| Classify urgency | `Anthropic` / `"claude-haiku-4-5"` | One number in, one of three words out. Any modern model does this correctly, so pay for the cheapest and fastest. |
| Check supplier risk | `Ollama` / `"llama3.2"` | Supplier names are sensitive business intelligence that must not leave the network. A self-hosted model keeps the data on-premise. |

The point is that you are not locked into one vendor per application: spend capability where accuracy is non-negotiable, drop to a cheap model where the task is trivial, and keep sensitive data on hardware you own — all by changing two fields.

## Common mistakes

- An unquoted model name. `Model` is a script field; a bare `gpt-4o` does not compile.
- Choosing a provider before checking its capabilities. Gemini cannot do structured output, xAI and Ollama cannot read PDFs, and only OpenAI and Ollama can embed. Nothing warns you until the provider rejects the request.
- Committing a real API key. Ship `${decrypt:}` and set the value in the Engine Cockpit.

## See also

- [Agent Setup](agent-setup.md) — configuring the agent element
- [Provider Capabilities](reference/capabilities.md) — the full support matrix
- [Variables](reference/variables.md) — every provider setting in one table
- [File Extraction](file-extraction.md) — passing images and PDFs to a model
- [RAG](rag.md) — where embedding support matters
