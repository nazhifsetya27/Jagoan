package com.nazhif.jagoan

/**
 * Decides whether a Jago notification is money going OUT (an expense to log),
 * money coming IN, or money moved between the user's own Pockets (INTERNAL).
 * The server only processes OUTGOING; the other two are logged there and ignored.
 *
 * Kept free of Android types so it can be unit-tested on the JVM.
 *
 * Why the order and the default look like this (changed 2026-11-27):
 * the old version checked outgoing keywords, then incoming keywords, and fell back
 * to INCOMING when nothing matched. "Payment with Jago Pay" (GoPay) notifications
 * matched no outgoing keyword, so every one of them was silently dropped as
 * INCOMING — 18 real payments in November 2026 alone (PLN tokens, GoFood, GoRide,
 * e-money top-ups), found only by reconciling against the bank statement.
 * A wrongly shown overlay costs one tap on "discard"; a wrongly ignored expense
 * costs a hole in the ledger nobody sees. So unknown notifications now fail OPEN.
 */
object NotificationClassifier {
    const val OUTGOING = "OUTGOING"
    const val INCOMING = "INCOMING"
    const val INTERNAL = "INTERNAL"

    /**
     * "Rp5.000.000 has been moved from your Main Pocket Pocket to your saving Pocket."
     * Checked before everything else because Pocket names are free text and may contain
     * any keyword below. Both sides must be "your": money leaving to someone else is not internal.
     */
    private val pocketMove = Regex("moved from your .+ pocket to your .+ pocket")

    /** "NAME has sent Rp7.000.000 to you." The \b keeps "to your …" from matching. */
    private val sentToYou = Regex("""has sent (rp|idr)\s*[\d.,]+ to you\b""")

    /** Unambiguous money-in phrases. Checked first so "received from GoPay" stays INCOMING. */
    private val strongIncoming = listOf(
        "you've received", "you have received", "received from", "incoming transfer",
        "money received", "refund", "cashback", "interest",
        "transfer masuk", "saldo masuk", "dana masuk", "diterima dari", "terima transfer",
        "pengembalian", "bunga",
    )

    /** Money-out phrases. */
    private val outgoing = listOf(
        "you've transferred", "you have transferred", "transferred to", "made a transfer",
        "you've paid", "you have paid", "paid to", "you've sent", "you have sent", "sent to",
        "withdrawal", "payment successful", "purchase", "top up", "topped up",
        // Jago Pay / GoPay / QRIS payments — the class of notification that used to be lost
        "jago pay", "payment with", "gopay", "qris", "debit",
        // Indonesian
        "transfer berhasil", "pembayaran", "transaksi berhasil", "berhasil dikirim",
        "tarik tunai", "transfer ke", "bayar ", "beli ", "pembelian",
    )

    /** Promo-ish words: only decide INCOMING when nothing above matched. */
    private val weakIncoming = listOf(
        "promo", "bonus", "reward", "hadiah", "menerima", "you've got", "you have got",
    )

    data class Result(val type: String, val matched: String?)

    fun classify(title: String, text: String): Result {
        val combined = "$title $text".lowercase()
        pocketMove.find(combined)?.let { return Result(INTERNAL, "pocket move") }
        sentToYou.find(combined)?.let { return Result(INCOMING, "has sent … to you") }
        strongIncoming.firstOrNull { combined.contains(it) }?.let { return Result(INCOMING, it) }
        outgoing.firstOrNull { combined.contains(it) }?.let { return Result(OUTGOING, it) }
        weakIncoming.firstOrNull { combined.contains(it) }?.let { return Result(INCOMING, it) }
        return Result(OUTGOING, null)
    }
}
