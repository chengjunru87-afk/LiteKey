package com.rubridge.ime.otp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OtpExtractorTest {

    @Before
    fun setUp() {
        OtpRepository.resetForTest()
    }

    @Test
    fun extractsChineseVerificationCodes() {
        assertEquals("482916", OtpExtractor.extractFromMessage("【支付宝】您的验证码是482916，5分钟内有效，请勿泄露。"))
        assertEquals("9031", OtpExtractor.extractFromMessage("【招商银行】本次登录校验码：9031，切勿告知他人。"))
        assertEquals("654321", OtpExtractor.extractFromMessage("654321是您的动态密码，用于身份验证。"))
    }

    @Test
    fun extractsRussianVerificationCodes() {
        assertEquals("4829", OtpExtractor.extractFromMessage("СберБанк: Код подтверждения: 4829. Никому не сообщайте."))
        assertEquals("739102", OtpExtractor.extractFromMessage("Госуслуги: одноразовый код 739102 для входа в систему"))
        assertEquals("592014", OtpExtractor.extractFromMessage("Никому не сообщайте пароль для входа 592014"))
    }

    @Test
    fun extractsEnglishVerificationCodes() {
        assertEquals("582910", OtpExtractor.extractFromMessage("G-582910 is your Google verification code."))
        assertEquals("49102", OtpExtractor.extractFromMessage("Telegram login code: 49102. Do not give this code to anyone."))
        assertEquals("881234", OtpExtractor.extractFromMessage("Your one-time OTP is 881234."))
    }

    @Test
    fun avoidsFalsePositivesOnOrdinaryMessages() {
        assertNull(OtpExtractor.extractFromMessage("2026年12月31日会议通知，请按时参加。"))
        assertNull(OtpExtractor.extractFromMessage("您尾号1234的银行卡消费500元，余额12800元。"))
        assertNull(OtpExtractor.extractFromMessage("Привет! Давай встретимся завтра в 15:00."))
        assertFalse(OtpExtractor.isSensitiveOtpText("2026"))
    }

    @Test
    fun clipboardExtractionHandlesPureCodeAndMessage() {
        assertEquals("482916", OtpExtractor.extractFromClipboard("482916"))
        assertEquals("739102", OtpExtractor.extractFromClipboard("Код подтверждения: 739102"))
        assertTrue(OtpExtractor.isSensitiveOtpText("482916"))
        assertNull(OtpExtractor.extractFromClipboard("2026"))
    }

    @Test
    fun repositoryConsumesAndExpiresCodes() {
        assertTrue(OtpRepository.offer("482916", "短信", nowMs = 1000L))
        assertEquals("482916", OtpRepository.getActive(nowMs = 2000L)?.code)

        // Consuming prevents re-offering the same code
        OtpRepository.consumeOrDismiss("482916")
        assertNull(OtpRepository.getActive(nowMs = 3000L))
        assertFalse(OtpRepository.offer("482916", "短信", nowMs = 4000L))

        // Auto-expires after 5 minutes
        assertTrue(OtpRepository.offer("990123", "通知", nowMs = 10_000L))
        assertNull(OtpRepository.getActive(nowMs = 10_000L + 6 * 60 * 1000L))
    }
}
