# Extending the application

## Start with a contract

For **every new feature**, write the product behavior first, define its interface
second, then describe integration and tests **before changing production code**.
Update the existing authority when possible. For a new area, add a page using
the [feature template](feature-template.md) and register it in the development
index and the [interface guide](interfaces.md). If a change spans several
areas, assign one primary owner and link to the other contracts. Mark planned
behavior explicitly until shipped. Keep the contract reviewable before code,
for example as the first commit of a feature series.

1. **Behavior.** Record the user goal, entry points, defaults, availability,
   intermediate states, failure and recovery. Show what a second client sees.
2. **Interface.** Specify the actual declaration or protocol, types, units,
   nullability, outputs, authority, errors, compatibility and cancellation.
   Reusing an existing API requires a link and the feature-specific preconditions.
3. **Integration.** Map construction, events, persistence, publication and release.
   Identify trust boundaries and which owner may mutate each piece of state.
4. **Proof.** Write tests against production owners. Compare state, visible
   output, command count and durable results before and after refactoring.
   Include denied, duplicate, delayed and cancelled operations when applicable.
5. **Close.** Reconcile planned and implemented behavior, examples and links.
   Record the contract section, implementation owner, test names and remaining
   limitations in review. A feature without a registered contract is incomplete.

For a bug fix preserving the contract, link the violated rule and add a regression
test. Correct an outdated rule first. A refactor records the unchanged behavior
and any changed interface. Reviewers verify ordering and meaning. A successful
syntax check cannot establish whether a product decision was documented first.

## Boundaries

| Responsibility | Owns | Must delegate |
| --- | --- | --- |
| View | layout, focus, animation, accessibility, transient overlays | eligibility, network, storage and durable actions |
| Presentation owner | immutable display inputs, derived availability, visit lifetime, event mapping | durable writes, credentials and run admission |
| Command owner | validate identity and permission again, serialize transitions, return explicit outcomes | rendering and UI lifetime |
| Storage or transport | transactions, encoding, schema and protocol compatibility | presentation and product decisions |

Use the smallest existing capability that expresses the operation. Avoid passing
a window, whole view model, entire runtime or writable state container to a leaf
for one value. Keep coordinated state in one snapshot when readers must see it
atomically. Make unavailable actions explicit. A hidden button alone cannot
enforce permission. Do not hide required behavior behind a default no-op callback.

Keep immutable inputs across suspension. Before applying a result, check the
owning visit, request, revision and cancellation state. Returning to the same ID
starts a new visit. Separate abandoning the view from cancelling accepted work.
Keep external calls outside shared locks. Define how cleanup and completion
race, who releases resources and when another command may start.

Put defaults and units with their domain owner. Pass localized labels through the
existing resource system. Prefer a small direct branch for a closed choice.
Introduce an interface for a real substitution or lifetime boundary. Avoid
pass-through layers, service locators and parameter bags created only to meet a
metric. Name types for their job. Reserve WebUI names for actual browser
integration. Visual references belong in comments or design documentation.

## Function and API budgets

| Measure | Design target | Review threshold |
| --- | ---: | ---: |
| Physical lines per named routine | 100 or fewer | over 200 |
| Declared parameters, including optional parameters | 8 or fewer | over 12 |

Use the target while designing. The architecture check rejects new overages
or growth beyond the recorded ceiling for an existing overage. The two measures
are independent. Shorten a routine by isolating a decision, effect or transaction.
Narrow arguments to a cohesive domain value or a focused event. Check callers
and test old and new outcomes. Never split an atomic decision just to reduce size.

A necessary exception needs a documented reason, alternatives, affected callers,
owner and focused tests. Review the precise changed limit. Remove obsolete entries
and ratchet down improved ones. Do not refresh the baseline blindly.

## Kotlin review

Run `./development/verify-architecture.ps1` after Gradle has resolved the project
compiler. The PSI scan covers non-local named functions including interface members,
extensions and Compose, plus constructor inputs in production source sets.
`Architecture/routines.tsv` records existing exceptions. Inspect extension groups,
lambda bodies and shared writers alongside direct class members. A file must also
satisfy the [source-size policy](kotlin-source-size-policy.md).

Compose collects the owning state and sends typed events. Keep permission mapping
and action dispatch outside composables. Hold scroll, focus and dialog state
locally. Key effects by the identity being observed and cancel observations on
disposal. See the [chat example](chat-presentation-boundary.md).

## Updating measured limits

Use `-ProposeRoutines <new-file>` with the architecture script after the Gradle build.
Generate a separate proposal and compare each row to its owner and test.
Accept verified reductions and removals. Review renames as moves. Never copy
increases into the inventory to make a failing check green. Follow the
[required closeout](operations.md#required-closeout-for-every-task).
