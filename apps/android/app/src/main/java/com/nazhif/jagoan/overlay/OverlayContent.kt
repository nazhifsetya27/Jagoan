package com.nazhif.jagoan.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowOverflow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import java.util.Locale

/** A category option shown as a chip in the overlay. */
data class OverlayCategory(val key: String, val label: String)

/** The transaction payload the overlay renders, sourced from the server's webhook response. */
data class OverlayTransaction(
    val transactionId: String,
    val amount: Double,
    val categories: List<OverlayCategory>,
    /** When and what it was, for an expense entered later; null for a fresh one. */
    val note: String? = null,
)

/** UI states driven by the controller as the confirm request progresses. */
sealed interface OverlayUiState {
    data object Editing : OverlayUiState
    data object Saving : OverlayUiState
    data object Success : OverlayUiState
    data class Error(val message: String) : OverlayUiState
}

// ---- Glass palette (intentionally fixed dark, independent of system theme) ----
private val CardBg = Color(0xF01A1B24)       // mostly-opaque dark (frosted, no see-through)
private val HairLine = Color(0x1FFFFFFF)
private val Accent = Color(0xFF6366F1)       // indigo
private val AccentSoft = Color(0xFFA5B4FC)
private val Muted = Color(0xFF8C8C9A)
private val FieldBg = Color(0x0DFFFFFF)
private val ChipBg = Color(0x0AFFFFFF)
private val ChipText = Color(0xFFCFCFDA)

/** Format an amount as Indonesian Rupiah, mirroring the server's Intl.NumberFormat("id-ID"). */
fun formatIdr(amount: Double): String {
    val format = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("id-ID"))
    format.maximumFractionDigits = 0
    return format.format(amount)
}

/** Strip the leading "Rp" the formatter adds, so we can style it separately. */
private fun amountDigits(amount: Double): String =
    formatIdr(amount).replace("Rp", "").trim()

/**
 * The floating "glass" overlay. Two states:
 *
 * - **minimized** = a compact pill showing just the amount, the OUTGOING tag, and an expand
 *   button. Tapping anywhere on it expands back to the full card. Purpose + category are
 *   kept alive by the controller (hoisted state), so nothing typed is lost.
 * - **expanded** (default) = the full card: amount + tag, a purpose field, a two-row category
 *   picker ("Lainnya" opens the full list), and compact actions. A collapse button sits in the top-right so
 *   the user can tuck it out of the way (e.g. to show a QRIS receipt to a merchant) without
 *   discarding the transaction.
 *
 * The amount is display-only (by design).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverlayContent(
    transaction: OverlayTransaction,
    uiState: OverlayUiState,
    purpose: String,
    onPurposeChange: (String) -> Unit,
    categories: List<OverlayCategory>,
    selectedKey: String?,
    onSelectCategory: (String) -> Unit,
    showAllCategories: Boolean,
    onShowAllChange: (Boolean) -> Unit,
    onMinimizeToggle: () -> Unit,
    onSave: (name: String, categoryKey: String?) -> Unit,
    onCancel: () -> Unit,
) {
    val isBusy = uiState is OverlayUiState.Saving || uiState is OverlayUiState.Success
    // No categories means the server could not reach Notion; saving without one still works.
    val categoryReady = selectedKey != null || categories.isEmpty()
    val canSave = purpose.isNotBlank() && categoryReady && !isBusy

    // Floating: full-width window, but margins + bottom gap keep the card off the edges.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .padding(top = 8.dp, bottom = 26.dp)
    ) {
        ExpandedCard(
            transaction = transaction,
            uiState = uiState,
            purpose = purpose,
            onPurposeChange = onPurposeChange,
            categories = categories,
            selectedKey = selectedKey,
            onSelectCategory = onSelectCategory,
            showAllCategories = showAllCategories,
            onShowAllChange = onShowAllChange,
            categoryReady = categoryReady,
            canSave = canSave,
            isBusy = isBusy,
            onMinimize = onMinimizeToggle,
            onSave = onSave,
            onCancel = onCancel,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpandedCard(
    transaction: OverlayTransaction,
    uiState: OverlayUiState,
    purpose: String,
    onPurposeChange: (String) -> Unit,
    categories: List<OverlayCategory>,
    selectedKey: String?,
    onSelectCategory: (String) -> Unit,
    showAllCategories: Boolean,
    onShowAllChange: (Boolean) -> Unit,
    categoryReady: Boolean,
    canSave: Boolean,
    isBusy: Boolean,
    onMinimize: () -> Unit,
    onSave: (name: String, categoryKey: String?) -> Unit,
    onCancel: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(CardBg)
            .border(1.dp, HairLine, RoundedCornerShape(26.dp))
            .padding(18.dp)
    ) {
        if (uiState is OverlayUiState.Success) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("✅", fontSize = 20.sp)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Tersimpan!",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            return@Box
        }

        Column {
            // Top: amount (left) + OUTGOING tag + collapse button (right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "Rp ",
                            color = AccentSoft,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            amountDigits(transaction.amount),
                            color = Color.White,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        transaction.note ?: "🎯 Pengeluaran baru",
                        color = Muted,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color(0x2E818CF8))
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text(
                            "OUTGOING",
                            color = AccentSoft,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    IconButton(
                        onClick = onMinimize,
                        enabled = !isBusy,
                        // Keep the header short: the card must fit above the keyboard.
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Ciutkan",
                            tint = Muted,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            OutlinedTextField(
                value = purpose,
                onValueChange = onPurposeChange,
                placeholder = { Text("Untuk keperluan apa?") },
                singleLine = true,
                enabled = !isBusy,
                shape = RoundedCornerShape(13.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    // The full category list and the keyboard do not fit on screen together.
                    .onFocusChanged { if (it.isFocused) onShowAllChange(false) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { if (canSave) onSave(purpose.trim(), selectedKey) },
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent,
                    unfocusedBorderColor = HairLine,
                    focusedContainerColor = FieldBg,
                    unfocusedContainerColor = FieldBg,
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = Accent,
                    focusedPlaceholderColor = Muted,
                    unfocusedPlaceholderColor = Muted,
                ),
            )

            if (categories.isNotEmpty()) {
                Spacer(Modifier.height(13.dp))
                CategoryPicker(
                    categories = categories,
                    selectedKey = selectedKey,
                    enabled = !isBusy,
                    showAll = showAllCategories,
                    onSelect = onSelectCategory,
                    onShowAll = { onShowAllChange(true) },
                )
            }

            if (uiState is OverlayUiState.Error) {
                Spacer(Modifier.height(8.dp))
                Text(
                    uiState.message,
                    color = Color(0xFFFF6B6B),
                    fontSize = 12.sp,
                )
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Says why "Simpan" is still disabled once the purpose is filled in.
                Text(
                    if (purpose.isNotBlank() && !categoryReady) "Pilih kategori dulu" else "",
                    color = AccentSoft,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel, enabled = !isBusy) {
                    Text("Batal", color = Muted, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onSave(purpose.trim(), selectedKey) },
                    enabled = canSave,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Accent,
                        contentColor = Color.White,
                        disabledContainerColor = Color(0x33FFFFFF),
                        disabledContentColor = Color(0x80FFFFFF),
                    ),
                ) {
                    if (uiState is OverlayUiState.Saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                    } else {
                        Text("Simpan", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * Collapsed: as many chips as fit in two rows, then "Lainnya". Expanded: every category, with
 * the keyboard closed to make room.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryPicker(
    categories: List<OverlayCategory>,
    selectedKey: String?,
    enabled: Boolean,
    showAll: Boolean,
    onSelect: (String) -> Unit,
    onShowAll: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val chips: @Composable () -> Unit = {
        categories.forEach { category ->
            GlassChip(
                label = category.label,
                selected = category.key == selectedKey,
                enabled = enabled,
                onClick = { onSelect(category.key) },
            )
        }
    }

    if (showAll) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 340.dp)
                .verticalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { chips() }
        return
    }

    val currentEnabled by rememberUpdatedState(enabled)
    val showAllClick by rememberUpdatedState {
        focusManager.clearFocus()
        keyboard?.hide()
        onShowAll()
    }
    val overflow = remember {
        FlowRowOverflow.expandIndicator {
            GlassChip(
                label = "Lainnya ▾",
                selected = false,
                enabled = currentEnabled,
                onClick = { showAllClick() },
            )
        }
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        maxLines = 2,
        overflow = overflow,
    ) { chips() }
}

@Composable
private fun GlassChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Accent else ChipBg)
            .border(
                1.dp,
                if (selected) Color.Transparent else HairLine,
                RoundedCornerShape(999.dp),
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(
            label,
            color = if (selected) Color.White else ChipText,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
