package com.carlog.presentation.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.carlog.R
import com.carlog.domain.model.ExpenseCategories

/** У старых расходов «Шины» и «Диски»: сами записи остаются, а новые — уже в «Колёсах» */
@Composable
fun MovedExpenseNote(category: String, modifier: Modifier = Modifier) {
    if (category !in ExpenseCategories.MOVED) return
    Text(
        text = stringResource(R.string.moved_expense),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.tertiary,
        modifier = modifier
    )
}
