package com.matheusantiquera.gardenmanager.feature.watering

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.matheusantiquera.gardenmanager.R
import com.matheusantiquera.gardenmanager.core.designsystem.GardenTheme

/** Gota numa caixa arredondada azul, o avatar das linhas de rega. */
@Composable
fun WaterIcon(modifier: Modifier = Modifier) {
    val colors = GardenTheme.colors
    Surface(modifier = modifier.size(40.dp), shape = RoundedCornerShape(12.dp), color = colors.waterContainer, contentColor = colors.water) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painter = painterResource(R.drawable.ic_water), contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

/** Botão redondo de regar. Enquanto [loading], mostra o carregamento e não aceita toques. */
@Composable
fun WaterButton(onClick: () -> Unit, contentDescription: String, loading: Boolean, modifier: Modifier = Modifier) {
    val colors = GardenTheme.colors
    Surface(modifier = modifier.size(44.dp), shape = CircleShape, color = colors.waterContainer, contentColor = colors.water) {
        IconButton(onClick = onClick, enabled = !loading) {
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.water)
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_water),
                    contentDescription = contentDescription,
                    modifier = Modifier.size(20.dp),
                    tint = colors.water,
                )
            }
        }
    }
}

/**
 * Caixa de seleção redonda do modo seleção, no lugar do [WaterButton]: preenchida com [checkedColor] (o azul da
 * água, por padrão) e o check quando [checked], só o contorno quando não. Ocupa 44dp, como o botão de regar,
 * para a linha não mudar de altura.
 */
@Composable
fun SelectCheck(
    checked: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    checkedColor: Color = GardenTheme.colors.water,
) {
    IconButton(onClick = onClick, modifier = modifier.size(44.dp)) {
        Surface(
            modifier = Modifier.size(26.dp),
            shape = CircleShape,
            color = if (checked) checkedColor else MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.surface,
            border = if (checked) null else BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (checked) {
                    Icon(painter = painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}
