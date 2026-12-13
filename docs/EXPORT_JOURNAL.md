# Export a HikeJournal archive

Run this on a trusted computer with Python dependencies installed and the
server-only Supabase configuration set (`SUPABASE_URL` and `SUPABASE_KEY`). The
key must never be placed in the export directory or shared with the archive.

```bash
export HIKEJOURNAL_EXPORT_ENV=production
python3 scripts/export_journal.py \
  --owner-id "$OWNER_ID" \
  --environment production \
  --output "$EXPORT_DIR" \
  --media all
```

The output path must not already exist. The exporter creates it with mode 700
and creates files with mode 600. Use a different output path for a new
snapshot. To continue an interrupted export, repeat the command with
`--resume`; the owner, environment, media mode, redaction mode, and saved table
fingerprints must still match. A changed journal requires a new output path so
one archive never combines two different snapshots.

The archive contains `index.html`, `journal.json`, stable-key CSV files under
`tables/`, segmented route GeoJSON, and a versioned `manifest.json`. The
manifest tracks row counts, fingerprints, media status, byte counts, SHA-256
checksums, missing objects, and incomplete runs. Exit code 2 means the export
needs attention; inspect `manifest.json` and rerun with `--resume` after the
cause is resolved. A missing stored object is reported and leaves the export
incomplete.

`--media inventory` lists media without downloading it. `--media none` writes
only structured journal data. `--redacted` additionally omits coordinates,
tracks, EXIF, stored media files, place identifiers/names, location text, and
account identity from the readable archive. A redacted export is for analysis,
not a complete personal backup.

Rows are scoped to one canonical account UUID after verifying its account and
provider identities. Legacy email ownership is included only when it maps
unambiguously to that account. Credentials, sessions, account entitlements,
provider secrets, signed URLs, and private photo storage paths are excluded.
Linked records are filtered through their owned parent records. This is a
server snapshot: unsynced phone-only work is not included.

The structured tables include synced checklist contents and operation history,
iNaturalist review jobs and decisions, Second Look candidates and research
questions with their linked photos and event history, Field Guide photo-view
reviews and blind-spot actions, permanent Trail Medal unlocks, report time-zone
preferences, and Yearbook editorial choices. Route comparisons, personal
coverage, and Botanical Atlas cells are derived from the exported hikes,
segmented routes, observations, and photo metadata; they are not stored as
separate journals. Run a new export after syncing the phone to include local
pending work.

Photos are exported in the stored variant: photos are optimized server copies
and videos are the uploaded phone originals when available. The manifest names
the variant and states whether an original is available. File names in the
archive are based on stable journal IDs so duplicate source names cannot
overwrite one another. The computer-side export has no access to phone-local
originals that were never uploaded.
