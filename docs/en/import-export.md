# Import & Export

Open **Settings → Data Control** to transfer or back up Agora data.

## Agora Archives

A `.agora` file is a ZIP archive. Selecting **Sandbox Home** uses format 7. Deselect it for format 6 and compatibility with older apps. Versions 1 through 7 can be imported.

Sandbox Home is selected by default for manual exports and default automatic backups. Existing custom selections are kept. It includes regular files and hidden files in `/home/agora`, not links, Linux system files or shared storage. Stop active writes before backing up. **Home can contain unencrypted credentials even with API Keys unchecked.** Keep the archive private and outside the sandbox. Choose Home during import to restore into a new `/home/agora/Restored-…` directory. Existing files stay in place.

When previous backups are detected after a reset, scheduled backups and cleanup pause for review. Copy the archives somewhere safe before importing. Reopen Agora to resume after reviewing the data.

Other available categories include:

- conversations, runs, messages, Tasks, Loops, and related graph data;
- attachments, tool media, and draft media;
- active memory, saved memories, and Skills;
- system prompts;
- application settings and an imported custom font;
- provider API keys and other secrets, only when explicitly selected.

!!! warning "Protect archives that contain secrets"
    Included secrets are stored unencrypted inside the archive. Store and transfer that file as carefully as the original credentials.

Before a native import, Agora loads a preview and lists the categories present. Choose **Merge**, **Replace**, or **Skip** independently for conversations, memories, system prompts, settings, and API keys. An archive version the installed app does not support displays an error and disables the Import confirmation.

Native preview loading, import, and export use non-cancelable circular progress dialogs labeled **Loading…**, **Importing…**, and **Exporting…** respectively.

## ChatGPT and Claude Imports

ChatGPT and Claude export ZIP files can be imported directly. Preview the export and choose which conversations to import.

- **Merge** keeps other existing conversations and imports the selected conversations.
- **Replace** deletes all existing conversations and keeps only the selected imported conversations. Agora shows a second destructive confirmation before it starts.

These imports use a non-cancelable percentage-based linear progress dialog. Claude attachment records may contain metadata without the original attachment bytes, depending on the source export.

## Automatic Backup

WorkManager can create periodic backups with a selected destination, schedule, category set, and retention policy. Android background scheduling is best-effort; battery policy and storage access can affect timing.

See [Privacy & Security](privacy.md).
