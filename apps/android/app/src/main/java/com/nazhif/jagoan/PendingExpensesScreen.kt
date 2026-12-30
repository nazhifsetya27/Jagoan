package com.nazhif.jagoan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.nazhif.jagoan.overlay.formatIdr
import com.nazhif.jagoan.ui.theme.JagoanAndroidTheme

/** Home screen while there are expenses that never made it to Notion. */
@Composable
fun PendingExpensesScreen(
    expenses: List<PendingExpense>,
    /** Id of the expense whose overlay is being opened, if any. */
    openingId: String?,
    onReenter: (PendingExpense) -> Unit,
    onDelete: (PendingExpense) -> Unit,
    onTestOverlayClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(Modifier.padding(bottom = 8.dp)) {
                Text(
                    "💰 Jagoan",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(20.dp))
                Text(
                    "Belum dicatat (${expenses.size})",
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Pengeluaran yang terlewat atau gagal tersimpan. Hapus kalau memang bukan pengeluaran.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(expenses, key = { it.id }) { expense ->
            PendingExpenseCard(
                expense = expense,
                isOpening = expense.id == openingId,
                enabled = openingId == null,
                onReenter = { onReenter(expense) },
                onDelete = { onDelete(expense) },
                modifier = Modifier.animateItem(),
            )
        }
        if (onTestOverlayClick != null) {
            item {
                OutlinedButton(onClick = onTestOverlayClick, modifier = Modifier.fillMaxWidth()) {
                    Text("🧪 Test Overlay")
                }
            }
        }
    }
}

@Composable
private fun PendingExpenseCard(
    expense: PendingExpense,
    isOpening: Boolean,
    enabled: Boolean,
    onReenter: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 14.dp, end = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatIdr(expense.amount),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    ExpenseRecorder.formatTime(expense.timeMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                expense.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (expense.maybeSaved) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Mungkin sudah tersimpan. Cek Notion dulu supaya tidak dobel.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDelete, enabled = enabled) { Text("Hapus") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onReenter, enabled = enabled) {
                    if (isOpening) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Catat")
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PendingExpensesScreenPreview() {
    JagoanAndroidTheme {
        PendingExpensesScreen(
            expenses = listOf(
                PendingExpense(101_400.0, "Rp101.400 to GoPay - PLN Token", 1_798_003_390_000),
                PendingExpense(8_997.0, "Rp8.997 GO-RIDE", 1_797_900_000_000, maybeSaved = true),
            ),
            openingId = null,
            onReenter = {},
            onDelete = {},
            onTestOverlayClick = {},
        )
    }
}
