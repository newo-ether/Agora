# Platform resource ownership

## Audio, voice and capture

| Operation | Owner and lifetime | Cancellation, interruption and late callbacks |
| --- | --- | --- |
| Markdown playback | `MarkdownAudioPlayerController` owns one Media3 player across sheets and conversation changes. Each load attaches its own listener. | Dismissing a sheet leaves playback active. Pause retains the item. Stop releases it and keeps speed. Reopening a track gets a new listener. Obsolete load errors, callbacks and seek timers cannot close a replacement player. Media3 handles focus and noisy output changes. |
| Composer dictation | `SpeechInputController` owns the recording session and final transcription. Android owns the system recognizer microphone. Cloud and local capture use the recorder and a transient focus request. | Focus loss and focus service errors leave dictation available. Finish abandons app focus. Finish and cancel serialize recorder release. A stopped reader can finish its last frame during the bounded join. Later samples cannot change the next waveform or finalized audio. Borrowed Bluetooth routes and newer device selections survive cleanup. Cancel detaches the session before cancelling its job. System recognition releases on startup failure, cancellation or completion and uses the accumulated transcript after eight seconds without a final callback. |
| Message speech | `SpeechOutputController` owns the abort flag, playback job and transient focus. `PcmAudioPlayer` owns the PCM queue, AudioTrack and encoded fallback player. | Each utterance has a distinct playback sink. Stop aborts audio and relinquishes focus. A replaced job cannot reset a newer message. PCM hold and resume retain buffered samples. The encoded fallback owns its temporary file until playback unwinds. |
| System synthesis | `SystemTtsEngine` serializes listener installation, chunk queuing and removal. Voice listing and playback share `SystemTtsConnection`. | Initialization has a ten-second timeout. A cancelled waiter leaves other callers intact. An abandoned attempt is released. Only its own status callback can settle it. Completion, stop and errors settle one utterance batch once. |
| Call notification | The foreground service mirrors one controller binding. Every start has its own opaque call ID, even if the conversation and UI phase match the previous call. | Mute and End target that call ID in immutable intent data. Mute also checks the current mute state. Cleanup of an older controller cannot remove the new binding. |
| Voice call | `VoiceCallAudioRouter` owns only the communication route and mode it changed. `DuplexVoiceEngine` owns focus and recorder resources. `VoiceEngineSlot` serializes opening with pending teardown. | Disconnect refreshes available routes. Hang-up detaches the engine and schedules release outside the UI scope. The next opener waits for all prior releases, including startup that lost its owner. Barge-in uses the existing hold, resume and commit policy. |
| Screen sharing | `VoiceScreenCaptureService` owns the projection, virtual display, reader and capture thread. `LiveVisionController` selects camera, screen or off. | A platform stop checks the projection identity on Main. Teardown invalidates the frame and preview before releasing resources. Reader close follows outstanding pixel copies. `ScreenFrameStore` checks the owner again after JPEG encoding. A new grant cannot receive an old frame. |

Bind the microphone permission result to the composer that requested it. Bind camera and
screen consent to the open call, including when the same conversation reopens. Each CameraX
analyzer retains its original lens binding through conversion. On disposal unbind only the
preview and analysis that this card installed. A lens switch invalidates the preceding frame.
A screen grant keeps the same ID from request through projection. Replacing or stopping the
request immediately clears the cached preview and frame. A delayed Android command cannot
adopt an old grant or stop its replacement. Test permission delivery through Compose in
`VoiceVisionPermissionTest` and frame ownership with synthetic images in `LiveVisionOwnershipTest`.

Each live voice turn owns its channel, worker and playback sink. Only the current turn may publish
speaking state or feed the echo reference. Reversible hold and resume remain on the same active
sink. Streaming synthesis and fallback downloads cancel their individual HTTP calls while blocked
in request execution or a response read. Local TTS shutdown enters cleanup even when the UI scope
has been cancelled, then waits off Main for the native synthesis lock. `VoiceTurnOwnershipTest`
covers blocked loopback responses, rapid replacement and the teardown lock.

Image dimensions, ordering, unavailable occurrences and the exact files used for preview and
requests follow [image processing](image-processing.md). Embedded inference shares a single
[local model queue](local-model-runtime.md).

### Smart Turn model ownership

Only a listening duplex session requests [Pipecat Smart Turn v3.2 CPU](https://huggingface.co/pipecat-ai/smart-turn-v3/tree/f766f81d3cfdf7737ac64aad813d91bbfd56bf93)
(BSD-2-Clause). No request occurs on startup, settings, dictation or Android system STT.
No audio, account credentials or chat state accompany the public HTTPS model request.
The session observer owns cancellation and localized download/fallback notices.
Serialize access to the private no-backup file, verify 8,679,182 bytes and the pinned
SHA-256 on every open and publish a fully verified sibling temporary file by atomic rename.
A cancelled transfer is discarded. Another call retries a missing or corrupt file.
Silero remains packaged. Listening and hangup never wait for networking or ORT initialization.
A detector closed during loading rejects and closes the late session.

## Speech profile edits

Recognition and synthesis use separate stores and share the record comparison in
`SpeechProfiles`. Serialize gestures for each controller. Selection, deletion and editing
must still target the record observed by the editor at commit. When reusing a provider
key, the selected provider, protocol and endpoint must still match the saved source.
A default provider can use its registered speech preset. A custom endpoint must
match the configured address. An editor leaves on success and retains its draft
on a rejected write. See [portable archives](import-export.md#speech-recognition-and-synthesis).

## Foreground service commands

For [message generation](message-generation.md), the requesting generation records a successful
lease on Main before returning to its worker. Cancellation can discard that return. The same
owner releases once after presentation and before posting a completion notification, including
when cleanup fails. If checkpoint settlement or a terminal transaction fails earlier, finalization
still releases the lease. A rejected start leaves the run active without a lease. Task and Loop
workers retain their existing WorkManager ownership.

If process importance cannot be established, skip the optional service. Keep
the initial promotion synchronous. A platform start denial after the request
stops the exact delivered command. A dataSync timeout stops immediately.
Both retire the instance without restarting from the old owners. Owners still
release normally and a later fresh request can attempt a new start. Record
only fixed event tags. Preserve unexpected promotion errors for diagnosis.

A regular WebUI service start posts the foreground notification before waiting for the app.
Check the durable enable switch and presence of a password before requesting a listener.
Repeated starts share the same wait and subscription. The notification Stop belongs to that
service instance. A Stop during startup waits for the container and persists Disable without
opening a listener. An old action that creates an otherwise idle service ends that delivery.
It cannot start a server or disable a successor. If saving Disable fails, stop the current
instance. The next foreground app launch checks the saved choice again. Retain
`START_NOT_STICKY` and the existing serialized WebUI server teardown.

## Tools, notifications and variants

- `ShellConfirmationController` serializes prompts. A notification mirrors the same process session
  and prompt ID. Backgrounding keeps it pending. A stale, cancelled or expired answer cannot grant
  session trust. A changed device identity, endpoint or credentials requires a new approval. No
  credential goes into the prompt. Phone and Local Sandbox approvals are separate from remote devices.
- `ShellToolAccess` intersects admitted targets with live settings. Recheck the selected device
  after confirmation and both endpoints of a file transfer. A foreground Shell progress event
  can suspend before Conch or SSH dispatch. Recheck the approved device after that event.
  `ShellDispatchTest` covers revocation during progress and a single approval for unchanged devices.
  `ShellFileTransfer` stages the local
  destination, checks size and hash and publishes only after cancellation checks. A failed remote
  commit attempts a bounded abort using an independent cleanup request.
- `ShellDurableJobExecutor` preserves the job ID on foreground wait expiry or polling failure.
  Cancellation of its foreground execution requests a bounded stop. Cancelling a separate wait
  releases that waiter. `SandboxJobStore` records interrupted local jobs on process restart without
  executing them again. Tool dispatch and error isolation for [MCP](mcp-tools.md) remain independent.
- `ProotSandboxManager` owns rootfs mutation, selection and publication. The installer populates a
  clean staging directory. Failed installation cleans staging. On retry the manager clears any
  abandoned staging tree. Package upgrades use the selected distribution's package manager.
- Both variants build `agora_proot`, including common atomic publication and managed-directory JNI.
  Play excludes Phone Use and broad shared-storage access while retaining the sandbox and private
  attachments. F-Droid gates the optional capabilities on live permissions. [Phone Use](phone-use.md)
  owns its accessibility checks, control lease, overlay, notification Stop and restart recovery.

## Verification

Use `VoiceCallNotificationTest` for same-conversation reopen, duplicate Mute and overlapping
bindings. Use `SpeechRecorderLifetimeTest` for cancellation during stop, interrupted reader
join, a borrowed route and focus errors. Run `GenerationForegroundLeaseGateTest`,
`GenerationCompletionEffectsExecutorTest` and `AgoraForegroundServiceLeaseTest` together to
cover dispatch cancellation, throwing callbacks and the platform owner count.
`WebUiServiceTest` exercises Android commands with a gated fake container.
`WebUiLifecycleTest` checks serialized start and stop work.

Run `MarkdownAudioPlayerControllerTest` with its fake player, state flow and virtual-time buffering
boundary. Exercise `VoiceEngineSlotTest`, `VoiceCallAudioRoutingTest`, `VoicePipelineTest`,
`SystemTtsConnectionTest`, `ScreenFrameStoreTest` and `BargeInCoordinatorTest`. Exercise both variants'
Shell confirmation, file transfer, durable job and MCP dispatch tests. Include the respective
`PhoneUseFlavorTest` classes, Play manifest checks and F-Droid rootfs, mutation and path tests.
Check microphone capture, real focus interruptions, output hotplug, projection revocation and
notification actions separately on Android. JVM fixtures cover ordering and ownership only.
