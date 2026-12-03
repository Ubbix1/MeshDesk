package com.example.network

/**
 * Encodes and decodes AnyDesk-style 9-digit numeric invite codes directly to/from
 * Tailscale CGNAT IPv4 addresses (100.64.0.0/10) with an embedded 2-digit integrity checksum.
 *
 * Bit budget:
 * - Second octet (64..127) -> 6 bits (0..63)
 * - Third octet (0..255) -> 8 bits
 * - Fourth octet (0..255) -> 8 bits
 * Total = 22 bits (0..4,194,303), plus 2 checksum digits (00..96), offset by +500,000,000
 * so every Tailscale IP maps deterministically to a 9-digit code in 500 000 000 .. 919 430 396.
 */
object InviteCodeCodec {

    private const val CODE_OFFSET = 500_000_000L

    fun encodeTailscaleIp(ip: String): String? {
        val parts = ip.trim().split(".")
        if (parts.size != 4) return null
        val o1 = parts[0].toIntOrNull() ?: return null
        val o2 = parts[1].toIntOrNull() ?: return null
        val o3 = parts[2].toIntOrNull() ?: return null
        val o4 = parts[3].toIntOrNull() ?: return null
        if (o1 != 100 || o2 !in 64..127 || o3 !in 0..255 || o4 !in 0..255) return null

        val packed = ((o2 - 64) shl 16) or (o3 shl 8) or o4
        val checksum = computeChecksum(packed)
        val raw = CODE_OFFSET + (packed.toLong() * 100L) + checksum
        val digits = raw.toString()
        return "${digits.substring(0, 3)} ${digits.substring(3, 6)} ${digits.substring(6, 9)}"
    }

    fun decodeTailscaleIp(inviteCodeInput: String): String? {
        val digits = inviteCodeInput.filter { it.isDigit() }
        if (digits.length != 9) return null
        val raw = digits.toLongOrNull() ?: return null
        if (raw < CODE_OFFSET || raw > 919_430_399L) return null

        val base = raw - CODE_OFFSET
        val packed = (base / 100L).toInt()
        val checksum = (base % 100L).toInt()
        if (checksum != computeChecksum(packed)) return null

        val o2 = ((packed ushr 16) and 0x3F) + 64
        val o3 = (packed ushr 8) and 0xFF
        val o4 = packed and 0xFF
        return "100.$o2.$o3.$o4"
    }

    private fun computeChecksum(packed: Int): Int {
        // Deterministic two-digit mod-97 integrity check
        val mixed = ((packed.toLong() * 31L) + 17L) % 97L
        return mixed.toInt()
    }
}
