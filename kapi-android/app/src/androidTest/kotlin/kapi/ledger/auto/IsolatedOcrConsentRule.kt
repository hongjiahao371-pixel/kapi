package kapi.ledger.auto

import androidx.test.platform.app.InstrumentationRegistry
import kapi.ledger.privacy.PrivacyAccess
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** In-memory fixture for consented scenarios. Never alter stored settings or a real app. */
class IsolatedOcrConsentRule : TestRule {
    override fun apply(base:Statement, description:Description):Statement = object : Statement() {
        override fun evaluate() {
            val ctx=InstrumentationRegistry.getInstrumentation().targetContext
            check(ctx.packageName in setOf("kapi.ledger.verify","kapi.ledger.familyverify","kapi.ledger.stockverify"))
            val previous=PrivacyAccess.allowed
            try {
                PrivacyAccess.update(true)
                base.evaluate()
            } finally {
                PrivacyAccess.update(previous)
            }
        }
    }
}
