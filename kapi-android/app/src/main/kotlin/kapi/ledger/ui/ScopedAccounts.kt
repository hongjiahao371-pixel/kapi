package kapi.ledger.ui

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kapi.ledger.AppContainer
import kapi.ledger.data.*

@Composable internal fun observeManagedAccounts(container:AppContainer):State<List<AccountEntity>> {
    val selected by container.bookSelection.selected.collectAsStateWithLifecycle()
    val ledger=managementLedger(selected)
    return remember(container,ledger) {container.db.accountDao().observeForLedger(ledger)}.collectAsStateWithLifecycle(initialValue=emptyList())
}
