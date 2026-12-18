package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.Account
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountSetupTest {
    @Test fun derivesStepFromRepositoryFlags() {
        val account = Account("demo", "Demo", "demo@example.invalid", null, false, false, true)
        assertEquals(AccountSetupStep.ACCOUNT, accountSetupStep(null))
        assertEquals(AccountSetupStep.KEY, accountSetupStep(account.copy(driveLinked = true)))
        assertEquals(AccountSetupStep.DRIVE, accountSetupStep(account.copy(hasApiKey = true)))
        assertEquals(AccountSetupStep.READY, accountSetupStep(account.copy(hasApiKey = true, driveLinked = true)))
    }
}
