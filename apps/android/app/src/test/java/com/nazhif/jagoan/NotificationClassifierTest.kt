package com.nazhif.jagoan

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationClassifierTest {
    private fun type(title: String, text: String) = NotificationClassifier.classify(title, text).type

    @Test
    fun transferOut_isOutgoing() {
        assertEquals(NotificationClassifier.OUTGOING,
            type("Transfer", "You've transferred Rp5.000 to BUDI SANTOSO"))
    }

    @Test
    fun receivedFromGoPay_staysIncoming() {
        // "gopay" is also an outgoing keyword; the strong incoming phrase must win.
        assertEquals(NotificationClassifier.INCOMING,
            type("Money in", "You've received Rp5.000 from GoPay"))
    }

    @Test
    fun jagoPayPayment_isOutgoing() {
        assertEquals(NotificationClassifier.OUTGOING,
            type("Payment with Jago Pay", "Rp101.400 to GoPay - PLN Token"))
    }

    @Test
    fun thankYouText_doesNotMeanIncoming() {
        // The old "terima " keyword matched "Terima kasih" and dropped real payments.
        assertEquals(NotificationClassifier.OUTGOING,
            type("Jago", "Terima kasih! Pembayaran Rp54.200 berhasil"))
    }

    @Test
    fun unknownNotificationWithAmount_failsOpen() {
        assertEquals(NotificationClassifier.OUTGOING, type("Jago", "Rp8.997 GO-RIDE"))
    }

    @Test
    fun refundAndCashback_areIncoming() {
        assertEquals(NotificationClassifier.INCOMING, type("Refund", "Refund Rp400.000 from Google"))
        assertEquals(NotificationClassifier.INCOMING, type("Yay", "Cashback Rp10.000 masuk"))
    }

    @Test
    fun moveBetweenOwnPockets_isInternal() {
        assertEquals(NotificationClassifier.INTERNAL,
            type("Jago", "Rp5.000.000 has been moved from your Main Pocket Pocket to your nazhif Pocket."))
        // Pocket names are free text: a keyword inside one must not change the result.
        assertEquals(NotificationClassifier.INTERNAL,
            type("Jago", "Rp50.000 has been moved from your Main Pocket Pocket to your GoPay refund Pocket."))
    }

    @Test
    fun someoneSentMoneyToYou_isIncoming() {
        assertEquals(NotificationClassifier.INCOMING,
            type("Jago", "BUDI SANTOSO has sent Rp7.000.000 to you. Need help? Contact Tanya Jago at 1500 746."))
    }

    @Test
    fun moneySentToSomeoneElse_staysOutgoing() {
        assertEquals(NotificationClassifier.OUTGOING,
            type("Jago", "Rp50.000 has been moved from your Main Pocket Pocket to BUDI"))
        assertEquals(NotificationClassifier.OUTGOING,
            type("Jago", "Jago has sent Rp50.000 to your landlord"))
    }

    @Test
    fun promoWithoutPayment_isIncoming() {
        assertEquals(NotificationClassifier.INCOMING, type("Promo", "Dapatkan bonus Rp10.000 minggu ini"))
    }
}
