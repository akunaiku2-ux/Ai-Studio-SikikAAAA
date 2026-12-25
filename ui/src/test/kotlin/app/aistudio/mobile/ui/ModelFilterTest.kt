package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ModelInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFilterTest {
    private fun model(
        thinking: Boolean = false,
        multimodal: Boolean = false,
        media: Boolean = false,
        fast: Boolean = false,
    ) = ModelInfo("m", "Model", null, null, null, thinking, multimodal, media, fast)

    @Test fun allMatchesEveryModel() {
        assertTrue(ModelFilter.ALL.matches(model()))
        assertTrue(ModelFilter.ALL.matches(model(thinking = true, multimodal = true, media = true, fast = true)))
    }

    @Test fun eachFilterFollowsItsCapabilityFlag() {
        assertTrue(ModelFilter.THINKING.matches(model(thinking = true)))
        assertFalse(ModelFilter.THINKING.matches(model()))
        assertTrue(ModelFilter.MULTIMODAL.matches(model(multimodal = true)))
        assertFalse(ModelFilter.MULTIMODAL.matches(model(thinking = true)))
        assertTrue(ModelFilter.MEDIA.matches(model(media = true)))
        assertFalse(ModelFilter.MEDIA.matches(model(fast = true)))
        assertTrue(ModelFilter.FAST.matches(model(fast = true)))
        assertFalse(ModelFilter.FAST.matches(model(media = true)))
    }
}
