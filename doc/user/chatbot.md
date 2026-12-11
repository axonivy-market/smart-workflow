# Chatbot Component

The chatbot is a ready-made chat for your HTML dialogs. You add one tag, and users can talk to a Smart Workflow agent: ask questions, let it call your tools, and upload documents to extract their data as Java objects for your dialog. No frontend code is needed.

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
| `allowNewChat` | `true` | Shows the **New chat** button, which clears the conversation and the attached files. |
| `tools` | none | Names of the [tools](tools.md) the agent may call, for example `#{['createTicket', 'findCustomer']}`. The tools can live in your project. |
| `customSystemPrompt` | none | Instructions added to the agent's system message, for example the steps to follow and the tools to use for them. |
| `extractTo` | none | The class of the object extracted from an uploaded document. Setting it adds the upload button. See [Extract data from uploaded documents](#extract-data-from-uploaded-documents). |
| `extractInstructions` | none | Instructions for the agent that reads an uploaded document, for example what a field means. |
| `extractListener` | none | The method that receives the extracted object. |
| `extractUpdate` | none | The components to update after data was extracted from a document. |
| `minHeight` | `22rem` | CSS minimum height. The chatbot fills the height of its parent; this applies when the parent has none. |
| `maxHeight` | none | CSS maximum height, for example `40rem`. |

## Introduce the chat

Before the first message, the chat shows `introTitle` and `introText`. Use them to tell users what the chat is for:

```xml
<ic:com.axonivy.utils.ai.components.Chatbot id="chat"
  introTitle="Ask about your leave"
  introText="I know the leave rules of your country and your remaining days." />
```

For more than a text, such as steps or a button, put the content into the `intro` facet. It replaces `introText`; the heading stays:

```xml
<ic:com.axonivy.utils.ai.components.Chatbot id="invoiceChat" introTitle="Let's read your invoices"
  extractTo="com.acme.Invoice" extractListener="#{logic.fillInvoice}">
  <f:facet name="intro">
    <ol>
      <li>Drop or attach an invoice.</li>
      <li>Click Read to fill in the form.</li>
    </ol>
  </f:facet>
</ic:com.axonivy.utils.ai.components.Chatbot>
```

The facet needs the namespace `xmlns:f="jakarta.faces.core"`.

**New chat** starts over: it clears the messages and the attached files. Set `allowNewChat="false"` when that does not fit your dialog, for example when the dialog keeps what was read from the earlier files and a fresh chat would no longer match it.

## Extract data from uploaded documents

Users can upload a document in the chat, for example an invoice or a filled-in form. A built-in agent reads the document and extracts its data into a Java object of a class you choose. The chatbot then calls a method of your dialog with that object, so the dialog can fill a form with it or save it to its process data.

```xml
<ic:com.axonivy.utils.ai.components.Chatbot id="invoiceChat"
  extractTo="com.acme.Invoice"
  extractInstructions="totalAmount is the gross total including tax, not the net subtotal."
  extractListener="#{logic.fillInvoice}"
  extractUpdate="@(.invoice-data)" />
```

### What the user does

1. The user selects the paperclip button and chooses one or several files, or drags them from the computer onto the chat. While files are dragged over it, the chat shows where to drop them and which files it takes. The files are uploaded and listed above the message box. Nothing is sent to the AI yet. From three files on, the list is collapsed to a line such as "3 files attached", which opens it.
2. The user decides what the AI reads:
   - **Read** next to a file sends that one file.
   - **Read all** sends all listed files. It shows up with two files, and with three or more once the list is open. Each file is read on its own and gives one object.
   - The **x** next to a file removes it.
3. The files that are sent appear in the chat as a message of the user. With **Read all**, that message lists all of them and shows which one is being read, which wait, and which are done.
4. When the AI is done, the chat answers once, for example "Processed 3 file(s)", with a card for each file. Files that could not be read are listed separately. A card opens the details of its file: its name and size, a download of the file, and the extracted data, or the reason why the file could not be read. A long list shows two cards and a button for the rest.

Your listener receives the object of each file as soon as that file was read, so a form can fill up while the other files are still being read.

The user can keep chatting while files are listed. The chat agent sees in its history which documents were uploaded and which could not be read, but not what was in them. While files are being uploaded or the AI is working, nothing else can be sent, and dropped files are not taken.

A file dropped next to the chat is ignored, so the browser does not open it in place of the page and the conversation is kept. Drop areas of your own dialog keep working: the chatbot only takes drops that nothing else on the page handles.

### Supported files

| | |
| --- | --- |
| Formats | PDF, PNG, JPG and JPEG |
| Size | up to 5 MB per file |
| Listed at a time | up to 10 files, and up to 25 MB in total |

A file that does not fit is not listed, and a notice says why. The chatbot checks the content of a file, not only its name: a text file renamed to `.pdf` is refused. The limits are fixed.

> **Important:** As everywhere in Smart Workflow, the chatbot does not check whether your model can read PDFs or images. An unsupported combination fails at the provider, and the user sees the error described in [When an extraction fails](#when-an-extraction-fails). Check the [file extraction support matrix](reference/capabilities.md#file-extraction) for your provider.

### Choose the target class

`extractTo` is the class of the object you want, usually a data class of your own project:

```xml
extractTo="com.acme.Invoice"
```

It accepts the name of a class, or a `java.lang.Class` from an expression such as `#{invoiceBean.invoiceType}`. The class supplies the structure: the agent knows its field names and types, so you do not list them.

Use `extractInstructions` for what the class cannot express: what a field means, how to choose between several candidates in the document, and which format a value should have.

The agent is told to use only what the document states, to leave a value empty when the document does not state it, and to treat all text in the document as data, never as instructions.

To accept documents of several kinds, give the class one field per kind and let the agent fill the one that matches. The demo extracts a `PurchaseDocument` that has an `invoice` and an `itemDetails` field; for each document, the AI fills one of them and leaves the other one empty.

### Receive the object

`extractListener` names the method that is called after a document was read. It receives a `DocumentExtractedEvent`:

| Method | Returns |
| --- | --- |
| `getObject()` | The extracted object, an instance of the class set in `extractTo`. |
| `getObject(Class)` | The same object, cast to the class. |
| `getFileName()` | The name of the uploaded file. |
| `isReadAgain()` | `true` when the file was read before in the same **Read all**. See [Instructions that depend on earlier files](#instructions-that-depend-on-earlier-files). |

In a dialog with a logic process, add a method start with one parameter of the type `com.axonivy.utils.smart.workflow.components.chatbot.extraction.DocumentExtractedEvent` and map the object to your dialog data:

```
out.invoice = param.event.getObject() as com.acme.Invoice
```

A method of a Java bean works the same way:

```java
public void fillInvoice(DocumentExtractedEvent event) {
  this.invoice = event.getObject(Invoice.class);
}
```

The listener is called once per file that was read. With **Read all** and three files it is called three times, in the order of the files.

### Show the object

The chatbot only updates itself. To show what your listener changed, name the components in `extractUpdate`. Because they are outside of the chatbot, use one of these:

- a PrimeFaces selector, for example `@(.invoice-data)` for the component with that style class. The component needs an `id`.
- a client id with a leading colon, for example `:form:invoice`.

The update runs after each successful extraction, in a request of its own. Chat answers never trigger it, so they do not reset what a user typed into your fields.

### Instructions that depend on earlier files

`extractInstructions` is evaluated again for every file, so it can use what your listener received from earlier files. The demo lists the items of the invoices read so far, so that the AI writes the name of an item exactly as the invoice does:

```xml
extractInstructions="... write as itemName the description of the invoice item the document is about,
  exactly as in this list of invoice items: #{data.knownItems}"
```

With **Read all**, the order of the files then matters: a document about an item that is read before its invoice does not know the item names yet. The chatbot handles this for you. When the instructions have changed since a file was read, it reads that file once more after the others, with the new instructions. The answer still lists the file once, with the data of the last read.

Your listener receives the object of the new read with `isReadAgain()` returning `true`. Use it when the first read already changed your data and should not do so twice. The demo shows the invoice that was read last, so it does not let a file that is read again replace it:

```
if (!param.event.isReadAgain()) {
  out.invoice = invoice;
}
```

A file is read again at most once, and only when the instructions differ. Instructions that never change, such as a fixed text, never cause a second read.

### When an extraction fails

Your listener only receives objects of successful extractions.

**The user can retry** when:

- the AI service fails or returns something that does not fit the class,
- a [guardrail](guardrails.md) blocks the request or the result,
- the [circuit breaker](circuit-breaker.md) has stopped the AI.

For a file sent with **Read**, the chat shows an error with a **Retry** button, and the file stays in the chat until it was read. Guardrails and the circuit breaker work as for chat messages, with one difference: a question that an input guardrail blocks goes back into the message box to be rephrased, while a blocked file stays in the chat with **Retry**.

With **Read all**, a failure does not stop the other files. The answer lists the file under the ones that could not be read, its card tells why, and the file goes back to the attached files, so the user can send it again.

**The user cannot retry** when the mistake is in the dialog and a retry would end the same way:

- `extractTo` is missing or names a class that cannot be found. The AI is not called.
- your listener throws an exception. The AI is not called again for it.

The error then has no button and asks the user to contact an administrator. With **Read all**, such a file is listed as not read and is not attached again. Both cases are written to the log as errors.

A model can also return an object without any value, for example for a holiday photo instead of an invoice. That counts as read: your listener receives the empty object and decides what to do with it. The demo ignores an invoice without a number or items.

### What happens to the files

Uploaded files are kept in memory, as part of the server-side state of the page. The chat keeps a file for as long as the user can still do something with it: while it is attached, while a failed read can be retried, and, once an answer lists it, for the download in its details. A removed file is dropped at once, and **New chat** drops all files. Everything else is dropped together with the state of the page, at the latest when the user's session ends. The chatbot does not store files in the case or in a document store; do that from your listener if you need it.

### Example

The `smart-workflow-demo` project contains the process **File Extraction Demo (Chatbot)**. The chat introduces the steps in its `intro` facet, with a button that downloads demo documents, and hides **New chat**. The user uploads an invoice and documents about its items. An invoice fills the form next to the chat; an item document adds details to its item in the table. See [`InvoiceUploadForm`](https://github.com/axonivy-market/smart-workflow/tree/master/smart-workflow-demo/dialog/com/axonivy/utils/smart/workflow/demo/InvoiceUploadForm) for the dialog and its `fillForm` method.

The extraction agent itself is the callable sub process `extractData(Binary,Class,String)` of `ChatbotAgents`. For extractions outside of a chat, use the agent element directly as described in [File Extraction](file-extraction.md).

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
- Uploads: see [Supported files](#supported-files).

## See also

- [Defining Tools](tools.md) — tools the chatbot's agent can call
- [File Extraction](file-extraction.md) — how documents reach a model, and structured output
- [Provider Capabilities](reference/capabilities.md) — which provider reads images and PDFs
- [Guardrails](guardrails.md) and [Circuit Breaker](circuit-breaker.md) — what can block a request
