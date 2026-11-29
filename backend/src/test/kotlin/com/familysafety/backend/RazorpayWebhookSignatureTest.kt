package com.familysafety.backend

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RazorpayWebhookSignatureTest {
    @Test fun validatesExactRawBodySignature() {
        val body = """{"event":"payment.captured","payload":{"payment":{"entity":{"id":"pay_123"}}}}"""
        val signature = razorpayWebhookSignature("webhook-secret", body)
        assertTrue(isValidRazorpayWebhookSignature("webhook-secret", body, signature))
    }

    @Test fun rejectsWrongSecretBodyAndMalformedSignature() {
        val body = """{"event":"payment.captured"}"""
        val signature = razorpayWebhookSignature("webhook-secret", body)
        assertFalse(isValidRazorpayWebhookSignature("wrong-secret", body, signature))
        assertFalse(isValidRazorpayWebhookSignature("webhook-secret", body + " ", signature))
        assertFalse(isValidRazorpayWebhookSignature("webhook-secret", body, "not-a-signature"))
        assertFalse(isValidRazorpayWebhookSignature("", body, signature))
    }
}
