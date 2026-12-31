package com.rubridge.ime.translate

import com.rubridge.ime.prefs.ListenerGender
import com.rubridge.ime.prefs.SpeakerGender
import com.rubridge.ime.prefs.TranslationTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationEngineTest {

    @Test
    fun languageDetectorIdentifiesRussianClipboardCorrectly() {
        assertTrue(LanguageDetector.isLikelyRussianForPeek("Привет, как дела?"))
        assertTrue(LanguageDetector.isLikelyRussianForPeek("Добрый день! Во сколько встреча?"))
        assertFalse(LanguageDetector.isLikelyRussianForPeek("你好，明天见"))
        assertFalse(LanguageDetector.isLikelyRussianForPeek("Hello world 123"))
        assertFalse(LanguageDetector.isLikelyRussianForPeek("а"))
    }

    @Test
    fun extractTargetSegmentTakesCurrentParagraph() {
        assertEquals("明天下午三点见", LanguageDetector.extractTargetSegment("第一行\n明天下午三点见"))
        assertEquals("你好世界", LanguageDetector.extractTargetSegment("你好世界"))
    }

    @Test
    fun normalizeOpenAiUrlHandlesBaseOrFullPath() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            TranslationEngine.normalizeOpenAiUrl("https://api.deepseek.com/v1")
        )
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            TranslationEngine.normalizeOpenAiUrl("https://api.deepseek.com/v1/chat/completions")
        )
    }

    @Test
    fun parseOpenAiAndCleanOutput() {
        val sampleJson = """
            {
              "choices": [
                {
                  "message": {
                    "role": "assistant",
                    "content": "  \"Привет! Как дела?\"  "
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = TranslationEngine.parseOpenAiResponse(sampleJson)
        assertEquals("Привет! Как дела?", TranslationEngine.cleanModelOutput(parsed))
    }

    @Test
    fun parseGeminiNativeResponse() {
        val sampleJson = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      { "text": "Здравствуйте, спасибо большое!" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = TranslationEngine.parseGeminiNativeResponse(sampleJson)
        assertEquals("Здравствуйте, спасибо большое!", TranslationEngine.cleanModelOutput(parsed))
    }

    @Test
    fun systemPromptIncludesGlossaryAndConversationContext() {
        val prompt = TranslationEngine.buildSystemPrompt(
            direction = TranslationDirection.ZH_TO_RU,
            tone = TranslationTone.POLITE,
            personalGlossary = "导师=научный руководитель",
            contextHistory = listOf(
                ContextTurn("other_ru", "Ты отправил файл?", "你发文件了吗？"),
                ContextTurn("me", "刚发过去了", "Только что отправил.")
            ),
            speakerGender = SpeakerGender.FEMALE,
            listenerGender = ListenerGender.MALE
        )
        assertTrue(prompt.contains("научный руководитель"))
        assertTrue(prompt.contains("Other person: Ты отправил файл?"))
        assertTrue(prompt.contains("User: 刚发过去了"))
        assertTrue(prompt.contains("FEMININE past-tense"))
        assertTrue(prompt.contains("listener ('you' / 你) is MALE"))
        assertTrue(prompt.contains("6-case declensions"))
    }

    @Test
    fun aiPinyinAndDirectPinyinToRussianPromptsBuiltCleanly() {
        val pyPrompt = TranslationEngine.buildPinyinCorrectionPrompt("莫斯科=Москва")
        assertTrue(pyPrompt.contains("spaceless Chinese Pinyin"))
        assertTrue(pyPrompt.contains("莫斯科=Москва"))

        val pyRuPrompt = TranslationEngine.buildPinyinToRussianPrompt(
            tone = TranslationTone.CASUAL,
            personalGlossary = "导师=научный руководитель",
            speakerGender = SpeakerGender.MALE,
            listenerGender = ListenerGender.FEMALE
        )
        assertTrue(pyRuPrompt.contains("spaceless Simplified Chinese Pinyin"))
        assertTrue(pyRuPrompt.contains("MASCULINE past-tense"))
        assertTrue(pyRuPrompt.contains("listener ('you' / 你) is FEMALE"))
    }
}
