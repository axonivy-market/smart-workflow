# Chatbot Component

The chatbot is a ready-made chat for your HTML dialogs. You add one tag, and users can talk to a Smart Workflow agent: ask questions and let it call your tools. No frontend code is needed.

The component lives in its own project, `smart-workflow-components`. Smart Workflow itself does not depend on it.

## Setup

Add the components project to your project's `pom.xml`, next to Smart Workflow and a [model provider](providers.md):

```xml
<dependency>
  <groupId>com.axonivy.utils.ai</groupId>
  <artifactId>smart-workflow-components</artifactId>
  <version>${smart.workflow.version}</version>
  <type>iar</type>
</dependency>
```

Then place the tag in a dialog. It must be inside an `h:form`, because it has no form of its own:

```xml
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:h="jakarta.faces.html"
  xmlns:ic="http://ivyteam.ch/jsf/component">
...
<h:form id="form">
  <ic:com.axonivy.utils.ai.components.Chatbot id="chat" />
</h:form>
```

The chatbot's requests only process the chatbot's own fields, so other fields of the same form are neither validated nor written to your data when the user chats.

## Attributes

| Attribute | Default | What it does |
| --- | --- | --- |
| `assistantName` | "AI assistant" | The name in the header of the chat. |
| `introTitle` | "How can I help?" | The heading the chat shows before the first message. |
| `introText` | "Ask a question about your work, and I'll do my best to answer it." | The text under the heading. The `intro` facet replaces it, see [Introduce the chat](#introduce-the-chat). |
| `allowNewChat` | `true` | Shows the **New chat** button, which clears the conversation. |
| `tools` | none | Names of the [tools](tools.md) the agent may call, for example `#{['createTicket', 'findCustomer']}`. The tools can live in your project. |
| `customSystemPrompt` | none | Instructions added to the agent's system message, for example the steps to follow and the tools to use for them. |
| `minHeight` | `22rem` | CSS minimum height. The chatbot fills the height of its parent; this applies when the parent has none. |
| `maxHeight` | none | CSS maximum height, for example `40rem`. |

## Introduce the chat

Before the first message, the chat shows `introTitle` and `introText`. Use them to tell users what the chat is for:

```xml
<ic:com.axonivy.utils.ai.components.Chatbot id="chat"
  introTitle="Ask about your leave"
  introText="I know the leave rules of your country and your remaining days." />
```

For more than a text, such as steps or a button, put the content into the `intro` facet. It replaces `introText`; the heading stays.

The facet needs the namespace `xmlns:f="jakarta.faces.core"`.

**New chat** starts over: it clears the messages. Set `allowNewChat="false"` when that does not fit your dialog.

## When the AI does not answer

| Situation | What the user sees |
| --- | --- |
| The AI service fails or returns nothing | An error with **Retry**. The question is kept. |
| An input guardrail blocks a question | An error. The question goes back into the message box, so the user can rephrase it. |
| An output guardrail blocks an answer | An error with **Retry**. |
| The circuit breaker has stopped the AI | A notice that the assistant is switched off, with **Retry**. |

## Limits

- The conversation is kept only while the page is open.
- The agent receives the last 20 messages as context.
- A message can have up to 2000 characters.

## See also

- [Defining Tools](tools.md) — tools the chatbot's agent can call
- [Guardrails](guardrails.md) and [Circuit Breaker](circuit-breaker.md) — what can block a request
