package page.farba.smalllight.core

/**
 * Embedded idempotency marker (ADR 0003):
 * `smalllight/v1;<originalBytes>;<policyId>`.
 *
 * Outputs are WebP, where ExifInterface stores this inside the XMP packet.
 * Reading is tolerant: an unparseable or foreign value never matches.
 */
object CompressionMarker {

    const val PREFIX = "smalllight/v1"
    const val XMP_NAMESPACE = "https://farba.page/smalllight/1.0/"

    data class Parsed(
        val originalBytes: Long,
        val policyId: String,
    )

    fun encode(originalBytes: Long, policyId: String): String {
        require(policyId.isNotEmpty() && !policyId.contains(';')) { "policyId must not contain ';'" }
        return "$PREFIX;$originalBytes;$policyId"
    }

    fun parse(value: String?): Parsed? {
        val text = value?.trim().orEmpty()
        if (!text.startsWith("$PREFIX;")) return null
        val parts = text.split(';', limit = 3)
        if (parts.size != 3) return null
        val bytes = parts[1].toLongOrNull() ?: return null
        val policyId = parts[2].takeIf { it.isNotBlank() } ?: return null
        return Parsed(originalBytes = bytes, policyId = policyId)
    }

    /** True when [value] is a marker from the exact [policyId]. */
    fun matchesPolicy(value: String?, policyId: String): Boolean =
        parse(value)?.policyId == policyId

    fun xmpPacket(marker: String): String = buildString {
        append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n")
        append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">")
        append("<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">")
        append("<rdf:Description rdf:about=\"\" xmlns:smalllight=\"")
        append(XMP_NAMESPACE)
        append("\" smalllight:compressed=\"")
        append(marker)
        append("\"/></rdf:RDF></x:xmpmeta>\n<?xpacket end=\"w\"?>")
    }

    /** Pulls `smalllight:compressed="…"` out of an existing XMP packet, if any. */
    fun extractFromXmp(xmp: String?): String? {
        if (xmp.isNullOrBlank()) return null
        val match = XMP_ATTR.find(xmp) ?: return null
        return match.groupValues[1]
    }

    private val XMP_ATTR = Regex("""smalllight:compressed\s*=\s*["']([^"']+)["']""")
}
