# Cross-device conversation history

The cross-project product, transport and acceptance contracts are maintained
under AgoraDesktop development in crdt-sync.md, e2e-transport.md and
sync-implementation-plan.md. The repository-local contract here owns Android
integration. External agent sessions remain separate.

## Offline graph projection

The pure core:model HistoryReplica consumes verified facts for a single root
incarnation. IDs and immutable payload commitments are lowercase hex encodings
of 32 bytes. A message refers to its real parent or to no parent. The digest
commits to immutable application data. No text comparison or local database
row ID establishes identity. The projection is independent of causal edit
ordering and transport. Validate authorization and payload commitments before
constructing facts. A closed root is never reopened.

Merge by set union. Keep incompatible definitions of one message quarantined
with dependent nodes. Keep incomplete chains pending and cycles quarantined.
Branch removal hides only that subtree, including late descendants. Preserve
hidden facts for recovery classification. Sorted IDs give a stable sibling
order. They imply no timeline order across different parents. No projection
writes Room, changes the selected path or triggers any execution.

Test resources include the same sync-graph-v1.json as AgoraDesktop development.
Its short numeric aliases expand to fixed-width hexadecimal IDs. Test bodies
are committed as UTF-8 SHA-256. These aliases and bodies are test notation
only. Verify fixture bytes and expected partitions together before integration.

## Integration boundaries

Room remains the graph authority. Inbound history cannot own a local live Run
or call admission, automation or completion. Future adapters must commit local
changes and pending replication together, and inbound history and applied
frontiers together. Do not load entire histories during startup. Direct
Dispatch requires separate authenticated admission. No provider, network,
credential store or schema dependency belongs in the pure projection.
