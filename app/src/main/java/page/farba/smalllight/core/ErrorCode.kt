package page.farba.smalllight.core

/** Failure codes shown in the report and stored in the journal (architecture.md). */
enum class ErrorCode(val wire: String) {
    DecodeFailed("decode_failed"),
    EncodeFailed("encode_failed"),
    VerifyFailed("verify_failed"),
    NoSavings("no_savings"),
    MetadataFailed("metadata_failed"),
    UnsupportedFormat("unsupported_format"),
    AlreadyCompressed("already_compressed"),
    MissingSource("missing_source"),
    ReplaceFailed("replace_failed"),
    MediaStoreStale("media_store_stale"),
    PermissionDenied("permission_denied"),
    NoSpace("no_space"),
    Cancelled("cancelled"),
    ThermalPause("thermal_pause"),
    SourceChanged("source_changed");

    companion object {
        fun fromWire(wire: String?): ErrorCode? = entries.firstOrNull { it.wire == wire }
    }
}
