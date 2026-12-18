package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ToolsConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class ActiveToolLabelsTest {
    @Test fun listsOnlyEnabledToolsAndNonblankFunctions() {
        assertEquals(emptyList<Int>(), activeToolLabels(ToolsConfig(functionDeclarationsJson = "  ")))
        assertEquals(listOf(R.string.run_search, R.string.run_code, R.string.run_functions),
            activeToolLabels(ToolsConfig(googleSearch = true, codeExecution = true, functionDeclarationsJson = "[]")))
    }
}
