# Circuit Breaker

The circuit breaker is an application-wide kill switch for AI. When it is on, Smart Workflow stops **every** agent call in the application — regardless of which guardrails an individual agent configures, and regardless of whether a user starts a brand new process.

Use it when AI must go offline immediately: a provider incident, a runaway cost situation, a leaked prompt, or a compliance hold.

It is controlled centrally by one Ivy variable, and it reports a stopped call to your processes as a dedicated BPM error so that you can define fallback routes for your business processes.

## Configuring the circuit breaker

Set `AI.CircuitBreaker.Enabled` in the **Engine Cockpit**, under **Variables**. The variable ships with this declaration and default:

```yaml
Variables:
  AI:
    # Emergency circuit breaker.
    CircuitBreaker:
      # "true" stops ALL AI agent calls in this application. "false" (or blank) allows them again.
      Enabled: "false"
```

| Value | Effect |
| --- | --- |
| `true` | All agent calls in the application are stopped |
| `false` | Agents run normally |

Process code can use `com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal` to write the same variable. Use `stopAll()` to also cancel active LLM requests in the current application on this engine node. A direct variable edit in the Engine Cockpit takes effect at the next guardrail check.

```java
public interface CircuitBreakerSignal {
  Optional<String> stopReason();

  static CircuitBreakerSignal defaultSignal();
  static void stopAll();
  static void resumeAll();
}
```

## Handling a stopped agent

When the circuit breaker stops a call, Smart Workflow raises the error code `smartworkflow:stop`. Catch it with an **Error Boundary Event** on the agent element, and from there the fallback is an ordinary part of your process — hand the work to a person, take a non-AI path, tell the user that AI is briefly unavailable, or park the case and pick it up later. Anything you can model in the process designer is open to you, so the fallback can be as simple or as complete as the business needs. The full recipe is in [Error Codes](reference/error-codes.md#catching-one).

Every agent call should have such a fallback. That is the point of the circuit breaker: the business process keeps running without AI instead of failing.

### Returning a stopped flag from a subprocess

When your agent lives inside a reusable callable subprocess, the caller usually has to decide what to do. Catch the error inside the subprocess and return it as a result parameter instead of letting it escape:

1. In the subprocess, add an Error Boundary Event for `smartworkflow:stop` on the agent element.
2. From the boundary event, run a Script step that sets a flag — for example `in.isStopped = true`.
3. Add the flag to the subprocess result parameters, next to the agent result.
4. In the calling process, branch on that flag with an **Alternative** and take the non-AI path when it is `true`.

The `SelfContainedAgent` process in the `smart-workflow-demo` project implements exactly this pattern.

## Observability

Stops at guardrail checks appear under `CircuitBreakerGuardrail` in [Guardrail records](observability.md#guardrail-records). Cancelling an active execution or HTTP request can raise `smartworkflow:stop` before the next guardrail check, without creating a guardrail record.

## Scope and limits

Know these boundaries before you rely on the circuit breaker:

- **Stopping one run** raises `smartworkflow:stop` for that invocation only. The application switch stays unchanged. If the workflow reaches another agent, it can proceed without `resumeAll()`.
- **Stopping the application** blocks new calls and cancels active runs on the current engine node. Resuming allows new calls. A stopped run stays stopped, even during an SDK retry delay.
- **Result mapping** starts only if no stop has been accepted. Once mapping begins, a stop by run ID returns `false`. Tools already running may finish and their effects cannot be undone.
- **Ivy timeouts and shutdown** cancel the active request and retain Ivy's error handling. They leave the application switch unchanged.
- **Provider requests** through the built-in clients can be cancelled before headers arrive or while reading a response. The provider may continue generating and billing. Custom clients manage their own cancellation.
- **REST configuration** requires the Apache HttpClient 5 cancellation feature on `langChain`. Agent requests fail explicitly if the feature is missing.

## Demo

The `ApplicationScope` process in the `smart-workflow-demo` project (`Patterns/CircuitBreaker`) is a working example with two start links:

| Start | Does |
| --- | --- |
| `runApplicationAgentsDemo` | Loads an invoice image from the CMS, extracts its content with an agent, then analyses it through the `SelfContainedAgent` subprocess |
| `stopApplicationAgents` | Calls `CircuitBreakerSignal.stopAll()`, stopping all agent calls |

Start the demo and trigger `stopApplicationAgents` while it runs to see both fallback styles: the error boundary event on the extraction agent, and the `isStopped` result flag returned by the analysis subprocess.

## See also

- [Error Codes](reference/error-codes.md) — catching `smartworkflow:stop`
- [Guardrails](guardrails.md) — the other way an agent call gets blocked
- [Observability](observability.md) — seeing stopped calls after the fact
