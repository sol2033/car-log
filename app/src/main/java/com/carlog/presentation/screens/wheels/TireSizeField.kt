package com.carlog.presentation.screens.wheels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.domain.model.TireSize
import com.carlog.domain.model.TireSizeFormat
import com.carlog.util.UiText
import com.carlog.presentation.components.text

/** В поле хранятся одни цифры, а «x», «R» и точка дорисовываются по маске */
class TireSizeTransformation(private val format: TireSizeFormat) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val masked = TireSize.masked(format, text.text)
        return TransformedText(AnnotatedString(masked), object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = TireSize.masked(format, text.text.take(offset)).length
            override fun transformedToOriginal(offset: Int) = format.mask.take(offset).count { it == '#' }
        })
    }

    override fun equals(other: Any?) = other is TireSizeTransformation && other.format == format
    override fun hashCode() = format.hashCode()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TireSizeField(
    format: TireSizeFormat,
    digits: String,
    onChange: (TireSizeFormat, String) -> Unit,
    error: UiText?
) {
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TireSizeFormat.entries.forEach { option ->
                FilterChip(
                    selected = option == format,
                    // Цифры другого формата значат другое: «225…» — не «22x5.…»
                    onClick = { if (option != format) onChange(option, "") },
                    label = {
                        Text(stringResource(if (option == TireSizeFormat.METRIC) R.string.tire_size_metric else R.string.tire_size_off_road))
                    }
                )
            }
        }
        OutlinedTextField(
            value = digits,
            onValueChange = { onChange(format, TireSize.digits(format, it)) },
            label = { Text(stringResource(R.string.tire_size)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            visualTransformation = TireSizeTransformation(format),
            isError = error != null,
            supportingText = {
                Text(
                    error?.text() ?: stringResource(
                        R.string.tire_size_hint, if (format == TireSizeFormat.METRIC) "225x75 R16" else "31x10.5 R15"
                    )
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
    }
}
