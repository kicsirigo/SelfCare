package com.selfcare.app.unit

import com.selfcare.app.data.remote.GeminiVisionResult
import com.selfcare.app.data.remote.GroqVisionProductClient
import com.selfcare.app.domain.cv.CheckInDailyContext
import com.selfcare.app.domain.cv.ImprovementTipCode
import com.selfcare.app.domain.cv.MetricInterpreter
import com.selfcare.app.domain.cv.MetricStatusLevel
import com.selfcare.app.domain.cv.ShelfProductSummary
import com.selfcare.app.domain.cv.TipVariant
import com.selfcare.app.ui.shelf.SmartScanQueryExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductAdviceAndCategoryTest {

    @Test
    fun `computeObjectiveRating personalizes tips with shelf creams and warns on missing SPF`() {
        val shelfWithoutSpf = listOf(
            ShelfProductSummary("Epiduo 0.1% / 2.5% Gel", "RX_TREATMENT", "Adapalene, Benzoyl Peroxide"),
            ShelfProductSummary("Cicaplast Baume B5+", "MOISTURIZER", "Panthenol, Madecassoside")
        )

        val result = MetricInterpreter.computeObjectiveRating(
            underEyeDelta = 6f,
            redness = 0.48f, // high redness -> triggers active irritation caution
            texture = 10f,
            lipDryness = 0.18f,
            blemishScore = 0.55f,
            blemishCount = 7,
            stubbleScore = 0.15f,
            shaveDue = false,
            shelfProducts = shelfWithoutSpf
        )

        assertEquals(2, result.usedShelfProductCount)
        val blemishTip = result.contextualTips.first { it.code == ImprovementTipCode.BLEMISHES }
        assertEquals(TipVariant.HAS_TARGETED_PRODUCT, blemishTip.variant)
        assertEquals("Epiduo 0.1% / 2.5% Gel", blemishTip.matchedProductName)

        val rednessTip = result.contextualTips.first { it.code == ImprovementTipCode.REDNESS }
        assertEquals(TipVariant.ACTIVE_IRRITATION_CAUTION, rednessTip.variant)

        assertTrue(result.contextualTips.any { it.code == ImprovementTipCode.SPF_WITH_ACTIVES })

        // Adding sunscreen removes the SPF_WITH_ACTIVES warning
        val shelfWithSpf = shelfWithoutSpf + ShelfProductSummary("Anthelios UV Fluid SPF 50+", "OTHER", "SPF 50")
        val resultWithSpf = MetricInterpreter.computeObjectiveRating(
            underEyeDelta = 6f,
            redness = 0.48f,
            texture = 10f,
            lipDryness = 0.18f,
            blemishScore = 0.55f,
            blemishCount = 7,
            stubbleScore = 0.15f,
            shaveDue = false,
            shelfProducts = shelfWithSpf
        )
        assertFalse(resultWithSpf.contextualTips.any { it.code == ImprovementTipCode.SPF_WITH_ACTIVES })
    }

    @Test
    fun `interpretTZoneShine classifies matte to high sebum shine levels`() {
        val optimal = MetricInterpreter.interpretTZoneShine(0.10f)
        assertEquals(MetricStatusLevel.OPTIMAL, optimal.level)
        assertTrue(optimal.scorePercent >= 90)

        val good = MetricInterpreter.interpretTZoneShine(0.32f)
        assertEquals(MetricStatusLevel.GOOD, good.level)

        val moderate = MetricInterpreter.interpretTZoneShine(0.55f)
        assertEquals(MetricStatusLevel.MODERATE, moderate.level)

        val high = MetricInterpreter.interpretTZoneShine(0.82f)
        assertEquals(MetricStatusLevel.HIGH, high.level)
        assertTrue(high.scorePercent < moderate.scorePercent)
    }

    @Test
    fun `inferCategoryFromText classifies vitamins medications hair and skincare`() {
        assertEquals("VITAMIN", SmartScanQueryExtractor.inferCategoryFromText("BioCo D3-vitamin 2000 NE étrend-kiegészítő"))
        assertEquals("MEDICATION", SmartScanQueryExtractor.inferCategoryFromText("Algoflex Forte 600 mg filmtabletta Ibuprofen"))
        assertEquals("SHAMPOO", SmartScanQueryExtractor.inferCategoryFromText("Nizoral 2% korpásodás elleni sampon"))
        assertEquals("OTHER", SmartScanQueryExtractor.inferCategoryFromText("CeraVe Foaming Facial Cleanser"))
    }

    @Test
    fun `groq vision parser accepts VITAMIN and MEDICATION categories`() {
        val client = GroqVisionProductClient()
        val vitaminResp = """
            {
              "choices": [{
                "message": {
                  "content": "{\"name\":\"Vitamin D3 2000 IU\",\"brand\":\"GAL\",\"category\":\"VITAMIN\",\"routineSlot\":\"MORNING\",\"ingredients\":\"Vitamin D3 (Cholecalciferol 50 mcg)\"}"
                }
              }]
            }
        """.trimIndent()
        val parsedVit = client.parseGroqResponseJson(vitaminResp)
        assertTrue(parsedVit is GeminiVisionResult.Success)
        assertEquals("VITAMIN", (parsedVit as GeminiVisionResult.Success).product.category)

        val medResp = """
            {
              "choices": [{
                "message": {
                  "content": "{\"name\":\"Sudocrem\",\"brand\":\"Teva\",\"category\":\"OINTMENT\",\"routineSlot\":\"EVENING\",\"ingredients\":\"Zinc Oxide, Panthenol\"}"
                }
              }]
            }
        """.trimIndent()
        val parsedMed = client.parseGroqResponseJson(medResp)
        assertTrue(parsedMed is GeminiVisionResult.Success)
        assertEquals("MEDICATION", (parsedMed as GeminiVisionResult.Success).product.category)
    }

    @Test
    fun `medinac isotretinoin switches tips to systemic care warns on vitamin A and flags SPF`() {
        val shelf = listOf(
            ShelfProductSummary("Medinac 20 mg", "MEDICATION", "Isotretinoin 20 mg"),
            ShelfProductSummary("Daily Multivitamin", "VITAMIN", "Vitamin A, Vitamin C, Zinc")
        )
        val result = MetricInterpreter.computeObjectiveRating(
            underEyeDelta = 4f,
            redness = 0.28f,
            texture = 12f,
            lipDryness = 0.35f,
            blemishScore = 0.65f,
            blemishCount = 7,
            stubbleScore = 0.12f,
            shelfProducts = shelf,
            dailyContext = CheckInDailyContext(morningRoutineDone = true)
        )

        assertTrue(result.contextualTips.any { it.code == ImprovementTipCode.ISOTRETINOIN_VITAMIN_A_WARNING })
        assertTrue(result.contextualTips.any { it.code == ImprovementTipCode.SPF_WITH_ACTIVES })
        val blemishTip = result.contextualTips.first { it.code == ImprovementTipCode.BLEMISHES }
        assertEquals(TipVariant.SYSTEMIC_MEDICATION_CARE, blemishTip.variant)
        assertEquals("Medinac 20 mg", blemishTip.matchedProductName)
    }

    @Test
    fun `vitamins hygiene and routine context personalize under eye lips and routine reminder`() {
        val shelf = listOf(
            ShelfProductSummary("Magnesium Bisglycinate", "VITAMIN", "Magnesium, Vitamin B6"),
            ShelfProductSummary("Bepanthen Lip Balm", "OTHER", "Panthenol, Petrolatum")
        )
        val result = MetricInterpreter.computeObjectiveRating(
            underEyeDelta = 14f,
            redness = 0.16f,
            texture = 5f,
            lipDryness = 0.40f,
            blemishScore = 0.05f,
            blemishCount = 0,
            stubbleScore = 0.10f,
            shelfProducts = shelf,
            dailyContext = CheckInDailyContext(
                morningRoutineDone = false,
                eveningRoutineDone = false,
                lipBalmLoggedToday = false
            )
        )

        val underEyeTip = result.contextualTips.first { it.code == ImprovementTipCode.UNDER_EYE }
        assertEquals(TipVariant.HAS_SUPPLEMENT_SUPPORT, underEyeTip.variant)
        assertEquals("Magnesium Bisglycinate", underEyeTip.matchedProductName)

        val lipTip = result.contextualTips.first { it.code == ImprovementTipCode.LIPS }
        assertEquals(TipVariant.HYGIENE_UNLOGGED_REMINDER, lipTip.variant)
        assertEquals("Bepanthen Lip Balm", lipTip.matchedProductName)

        assertTrue(result.contextualTips.any { it.code == ImprovementTipCode.ROUTINE_REMINDER })
        assertTrue(result.level != MetricStatusLevel.OPTIMAL)
    }
}
