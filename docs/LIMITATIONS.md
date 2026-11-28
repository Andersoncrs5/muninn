- **User-defined types are not converted.** Enum, domain and composite columns are decoded
  (raw text is preserved), but `PgTypes` rejects them with `UnsupportedTypeException`.
  The decoder keeps their qualified names for diagnostics.
- **No origin filtering.** Transactions replicated into the source from another node are
  captured like any other. Bidirectional setups would need origin-based echo filtering,
  which v1 does not implement.