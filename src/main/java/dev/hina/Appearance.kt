package dev.hina

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

internal val cantarell =
    FontFamily(Font(R.font.cantarell), Font(R.font.cantarell_bold, FontWeight.Bold))

private val base = Typography()
internal val hinaType =
    base.copy(
        displaySmall = base.displaySmall.copy(fontFamily = cantarell),
        headlineLarge = base.headlineLarge.copy(fontFamily = cantarell),
        headlineSmall = base.headlineSmall.copy(fontFamily = cantarell),
        headlineMedium = base.headlineMedium.copy(fontFamily = cantarell),
        titleLarge =
            base.titleLarge.copy(
                fontFamily = cantarell,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
            ),
        titleMedium =
            base.titleMedium.copy(
                fontFamily = cantarell,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            ),
        titleSmall = base.titleSmall.copy(fontFamily = cantarell),
        bodyLarge =
            base.bodyLarge.copy(fontFamily = cantarell, fontSize = 17.sp, letterSpacing = 0.sp),
        bodyMedium =
            base.bodyMedium.copy(fontFamily = cantarell, fontSize = 15.sp, letterSpacing = 0.sp),
        bodySmall =
            base.bodySmall.copy(fontFamily = cantarell, fontSize = 14.sp, letterSpacing = 0.sp),
        labelLarge =
            base.labelLarge.copy(fontFamily = cantarell, fontSize = 15.sp, letterSpacing = 0.sp),
        labelMedium =
            base.labelMedium.copy(fontFamily = cantarell, fontSize = 14.sp, letterSpacing = 0.sp),
        labelSmall = base.labelSmall.copy(fontFamily = cantarell),
    )

internal fun hinaColors(dark: Boolean): ColorScheme {
    val ink = if (dark) Color.White else Color(0xff333333)
    val main = if (dark) Color(0xff181818) else Color(0xfffafafa)
    val sidebar = if (dark) Color(0xff202020) else Color(0xfff2f2f2)
    val card = if (dark) Color(0xff272727) else Color.White
    val border = if (dark) Color(0xff393939) else Color(0xffdddddd)
    val muted = if (dark) Color(0xffababab) else Color(0xff686868)
    val accent = Color(0xff3584e4)
    val selected = if (dark) Color(0xff303c48) else Color(0xffdce9f7)
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = if (dark) Color(0xff83b8ff) else Color(0xff245da8),
        onPrimary = if (dark) Color(0xff152a46) else Color.White,
        primaryContainer = accent,
        onPrimaryContainer = Color.White,
        secondary = if (dark) Color(0xff99c1f1) else Color(0xff245da8),
        onSecondary = main,
        secondaryContainer = selected,
        onSecondaryContainer = ink,
        tertiaryContainer = selected,
        onTertiaryContainer = ink,
        background = main,
        onBackground = ink,
        surface = main,
        onSurface = ink,
        surfaceTint = Color.Transparent,
        surfaceVariant = sidebar,
        onSurfaceVariant = muted,
        surfaceContainerLowest = main,
        surfaceContainerLow = sidebar,
        surfaceContainer = card,
        surfaceContainerHigh = card,
        surfaceContainerHighest = if (dark) Color(0xff333333) else Color(0xffe6e6e6),
        outline = muted,
        outlineVariant = border,
        error = if (dark) Color(0xffff6b73) else Color(0xffbd252b),
    )
}

internal val ColorScheme.dark
    get() = background.luminance() < 0.4f

internal fun ColorScheme.priority(value: Int) =
    when (value) {
        1 -> if (dark) Color(0xffff7066) else Color(0xffd9383a)
        2 -> if (dark) Color(0xffff9a14) else Color(0xffda770e)
        3 -> if (dark) Color(0xff5297ff) else Color(0xff3973ba)
        else -> if (dark) Color(0xff585858) else Color(0xffb3b3b3)
    }

internal fun ColorScheme.tabColor(key: String) =
    when (key) {
        "inbox",
        "all" -> if (dark) Color(0xff99c1f1) else Color(0xff3584e4)
        "today" -> if (dark) Color(0xff33d17a) else Color(0xff119956)
        "next" -> if (dark) Color(0xffdc8add) else Color(0xff9141ac)
        "completed" -> if (dark) Color(0xffffbe6f) else Color(0xffe6750e)
        "tomorrow" -> if (dark) Color(0xfff6d32d) else Color(0xffbc8b00)
        "recurring" -> if (dark) Color(0xffff7b63) else Color(0xffe01b24)
        "trash" -> onSurfaceVariant
        else -> if (dark) Color(0xffcdab8f) else Color(0xff986a44)
    }

@Composable
internal fun TabIcon(key: String, size: Int = 24) {
    val icon =
        when (key) {
            "inbox" -> R.drawable.ic_mailbox
            "today" -> R.drawable.ic_star_outline
            "next" -> R.drawable.ic_month
            "completed",
            "all" -> R.drawable.ic_check_round
            "recurring" -> R.drawable.ic_repeat
            "tomorrow" -> R.drawable.ic_sunrise
            "trash" -> R.drawable.ic_trash
            else -> R.drawable.ic_tag_outline
        }
    val color = MaterialTheme.colorScheme.tabColor(key)
    Icon(
        painterResource(icon),
        null,
        Modifier.size(size.dp)
            .background(color.copy(alpha = .14f), RoundedCornerShape(6.dp))
            .padding(4.dp),
        tint = color,
    )
}

@Composable
internal fun ProjectRing(color: Color?, progress: Float, size: Int = 21) {
    val tint = color ?: MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(size.dp)) {
        val stroke = 2.dp.toPx()
        drawCircle(tint, radius = this.size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
        val margin = 4.dp.toPx()
        if (progress > 0f)
            drawArc(
                tint,
                -90f,
                360f * progress.coerceIn(0f, 1f),
                true,
                topLeft = androidx.compose.ui.geometry.Offset(margin, margin),
                size =
                    androidx.compose.ui.geometry.Size(
                        this.size.width - 2 * margin,
                        this.size.height - 2 * margin,
                    ),
            )
    }
}

@Composable
internal fun DateBadge(
    day: String,
    today: LocalDate,
    repeat: Boolean,
    overdue: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val color =
        when {
            overdue -> if (colors.dark) Color(0xffff5681) else Color(0xffbb1648)
            day == today.toString() -> if (colors.dark) Color(0xff37c778) else Color(0xff128042)
            else -> colors.primary
        }
    val date = remember(day) { runCatching { LocalDate.parse(day) }.getOrNull() }
    Row(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = .12f))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            date?.let { prettyDay(it, today, isRussian()) } ?: day,
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodySmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (repeat)
            Icon(
                painterResource(R.drawable.ic_repeat),
                text("Recurring|Повтор"),
                Modifier.size(13.dp),
                tint = color,
            )
    }
}
