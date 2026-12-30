# Contributing to Agora

Human and automated contributors start with the [development workflow](development/README.md).
Before any operation identify the checkout, branch, current changes, requested
outcome and permitted effects. Follow the [operation guide](development/operations.md)
and applicable local project instructions. An inspection, patch, commit,
installation, push and release have separate scopes.

## Before changing behavior

1. Locate the owner in [architecture](ARCHITECTURE.md) and select the feature
   contract in the development workflow. Add a missing contract first.
2. Write the [product behavior and examples](development/feature-template.md),
   then define the [interface](development/interfaces.md), integration path and
   tests. Mark proposed work clearly. For refactors record preserved behavior,
   changed ownership, concurrency invariants and rollback.
3. Read [extension rules](development/extension-guide.md), [shared behavior](development/cross-client-parity.md)
   and the affected [loop](development/agent-loop-parity.md) or [component](development/ui-components.md)
   contracts. Use the existing owner and a narrow boundary.

## Before handing off

Review the combined diff. Update architecture and affected contracts in the
same change. Run the documented checks including `./development/verify-docs.ps1`
under PowerShell 7 and supply `-PeerRoot` for shared work. Record both
[behavior consistency and regression evidence](development/operations.md#required-closeout-for-every-task)
even for a local change without a pull request. Use the [review template](.github/pull_request_template.md).
State skipped cases and outstanding risks. Never include credentials, private
logs or conversation content in review evidence.
