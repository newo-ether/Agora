# Feature contract template

Copy the relevant sections into the owning contract **before implementation**.
Replace every prompt with a decision. Use a new file only for a new domain and link
it from the development index. A small change can use the same headings in a short
subsection. Keep the contract current when a decision changes.

## 1. Product behavior

- Who initiates the action, from which surfaces, and with what permissions?
- What is observable before, during and after it? Specify defaults, availability,
  progress, empty states, errors, retry, cancellation, navigation and restart.
- What stays unchanged? Cover other clients, old data and unsupported environments.
- Give at least one ordinary example and one conflicting or delayed example.

| Given | Event | Expected output and durable change | Must remain unchanged |
| --- | --- | --- | --- |
| Initial state and owner | User action or callback | Result and next state | Unrelated identities and data |

### UI decisions before implementation

For any visible or interactive change, follow [Before any UI change](ui-components.md#before-any-ui-change).
Complete these decisions for the affected states. A short annotated sketch and an existing
component reference can cover several rows.

| Decision | Record before coding |
| --- | --- |
| Entry and actions | Trigger, available actions, feedback, completion, Back, cancel and recovery |
| Layout | Content order, groups, alignment, spacing, action anchors, resizing and overflow |
| Visual reference | Approved screen, theme roles, text and icon sizes, shapes, transitions and reduced motion |
| Shared control | Existing owner, shared variant or extraction, original and new callers, feature-specific inputs |
| Acceptance | Reference comparison, state changes, input and accessibility checks, regression cases for each caller |

## 2. Interface

Name the existing owner and source path. Write the proposed signature, message
schema or event shape. For a reused API link its declaration and specify this
feature's inputs and outcomes. Mark proposed APIs as planned until implemented.

| Input or output | Type and units | Required, default or absent | Validation and failure |
| --- | --- | --- | --- |
| Field or event | Domain type | Compatibility rule | Rejection or fallback |

Define caller and callee responsibilities, thread or dispatcher, ordering,
cancellation, timeout, retry and duplicate handling. Identify the authoritative
state, exact identity checks and atomic commit point. Specify how accepted work
survives caller cancellation. State what may be logged and what must stay private.

## 3. Integration

Trace entry → state owner → command → persistence or external effect → observation.
Name registration and construction sites, dependency direction, subscription
lifetime and cleanup. List affected contracts, clients, storage, migration and
rollback. Document any new permission or capability and revalidate it on use.

## 4. Verification and maintenance

Tie each behavior row to a production-path test or a reproducible manual check.
Cover negative and out-of-order cases. Record the relevant commands, supported
platforms, untested conditions and rollback criteria. Update links, examples and
user-facing documentation with the implementation. Keep private run evidence
outside this document.

Use the [closeout table](operations.md#required-closeout-for-every-task) for both
behavior consistency and regression evidence. Include the peer where applicable.
