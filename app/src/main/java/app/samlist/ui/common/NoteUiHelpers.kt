package app.samlist.ui.common

import android.content.Context
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalPharmacy
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.os.LocaleListCompat
import app.samlist.R
import app.samlist.data.grocery.GroceryAisle
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.ui.theme.LocalSamlistDarkTheme
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

@StringRes
fun NoteType.labelRes(): Int = when (this) {
    NoteType.CHECKLIST -> R.string.note_type_checklist
    NoteType.BULLET_LIST -> R.string.note_type_bullet
    NoteType.TEXT -> R.string.note_type_text
}

@StringRes
fun NoteColor.labelRes(): Int = when (this) {
    NoteColor.DEFAULT -> R.string.color_default
    NoteColor.SAGE -> R.string.color_sage
    NoteColor.SAND -> R.string.color_sand
    NoteColor.SKY -> R.string.color_sky
    NoteColor.BLOSSOM -> R.string.color_blossom
    NoteColor.LAVENDER -> R.string.color_lavender
}

@StringRes
fun NoteCategory.labelRes(): Int = when (this) {
    NoteCategory.NONE -> R.string.category_none
    NoteCategory.GROCERY -> R.string.category_grocery
    NoteCategory.PHARMACY -> R.string.category_pharmacy
    NoteCategory.HARDWARE -> R.string.category_hardware
    NoteCategory.HOME -> R.string.category_home
    NoteCategory.ERRAND -> R.string.category_errand
}

fun NoteCategory.icon(): ImageVector = when (this) {
    NoteCategory.NONE -> Icons.Default.Tag
    NoteCategory.GROCERY -> Icons.Default.ShoppingCart
    NoteCategory.PHARMACY -> Icons.Default.LocalPharmacy
    NoteCategory.HARDWARE -> Icons.Default.Build
    NoteCategory.HOME -> Icons.Default.Home
    NoteCategory.ERRAND -> Icons.Default.CheckCircle
}

@StringRes
fun GroceryAisle.labelRes(): Int = when (this) {
    GroceryAisle.PRODUCE -> R.string.aisle_produce
    GroceryAisle.BAKERY -> R.string.aisle_bakery
    GroceryAisle.DAIRY -> R.string.aisle_dairy
    GroceryAisle.MEAT_FISH -> R.string.aisle_meat_fish
    GroceryAisle.PANTRY -> R.string.aisle_pantry
    GroceryAisle.FROZEN -> R.string.aisle_frozen
    GroceryAisle.DRINKS -> R.string.aisle_drinks
    GroceryAisle.HYGIENE_HOME -> R.string.aisle_hygiene_home
    GroceryAisle.OTHER -> R.string.aisle_other
}

@Composable
fun NoteColor.cardContainerColor(): Color {
    val dark = LocalSamlistDarkTheme.current
    return when (this) {
        NoteColor.DEFAULT -> MaterialTheme.colorScheme.surface
        NoteColor.SAGE -> if (dark) Color(0xFF1A2B26) else Color(0xFFE7F4EE)
        NoteColor.SAND -> if (dark) Color(0xFF2B261C) else Color(0xFFFAF2DF)
        NoteColor.SKY -> if (dark) Color(0xFF1A2632) else Color(0xFFE5F1FB)
        NoteColor.BLOSSOM -> if (dark) Color(0xFF311F25) else Color(0xFFFBEAF0)
        NoteColor.LAVENDER -> if (dark) Color(0xFF262033) else Color(0xFFF0EBFA)
    }
}

@Composable
fun NoteColor.accentDotColor(): Color = when (this) {
    NoteColor.SAGE -> Color(0xFF10B981)
    NoteColor.SAND -> Color(0xFFF59E0B)
    NoteColor.SKY -> Color(0xFF3B82F6)
    NoteColor.BLOSSOM -> Color(0xFFEC4899)
    NoteColor.LAVENDER -> Color(0xFF8B5CF6)
    NoteColor.DEFAULT -> MaterialTheme.colorScheme.primary
}

@Composable
fun NoteColor.swatchColor(): Color {
    val dark = LocalSamlistDarkTheme.current
    return when (this) {
        NoteColor.DEFAULT -> MaterialTheme.colorScheme.surfaceVariant
        NoteColor.SAGE -> if (dark) Color(0xFF3E7A6A) else Color(0xFFA8DFC9)
        NoteColor.SAND -> if (dark) Color(0xFF847144) else Color(0xFFF1D79B)
        NoteColor.SKY -> if (dark) Color(0xFF3D6F99) else Color(0xFFA9D4F5)
        NoteColor.BLOSSOM -> if (dark) Color(0xFF945169) else Color(0xFFF3BACD)
        NoteColor.LAVENDER -> if (dark) Color(0xFF6B5994) else Color(0xFFCEBFF2)
    }
}

fun formatRelativeTimestamp(context: Context, timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val diffMs = (nowMs - timestampMs).coerceAtLeast(0L)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMs)
    val hours = TimeUnit.MILLISECONDS.toHours(diffMs)
    val days = TimeUnit.MILLISECONDS.toDays(diffMs)

    return when {
        minutes < 1 -> context.getString(R.string.time_just_now)
        minutes < 60 -> context.getString(R.string.time_minutes_ago, minutes)
        hours < 24 -> context.getString(R.string.time_hours_ago, hours)
        days == 1L -> context.getString(R.string.time_yesterday)
        days < 7L -> context.getString(R.string.time_days_ago, days)
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(timestampMs))
    }
}

fun formatReminderTime(timestampMs: Long): String {
    return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timestampMs))
}

@StringRes
fun AppThemeMode.labelRes(): Int = when (this) {
    AppThemeMode.SYSTEM -> R.string.theme_system
    AppThemeMode.LIGHT -> R.string.theme_light
    AppThemeMode.DARK -> R.string.theme_dark
}

enum class AppLanguage(val tag: String, val nativeLabel: String, @StringRes val labelRes: Int? = null) {
    SYSTEM("", "", R.string.language_system),
    ENGLISH("en", "English"),
    SWEDISH("sv", "Svenska"),
    NORWEGIAN("nb", "Norsk (Bokmål)"),
    DANISH("da", "Dansk"),
    FINNISH("fi", "Suomi"),
    GERMAN("de", "Deutsch"),
    SPANISH("es", "Español"),
    FRENCH("fr", "Français"),
    DUTCH("nl", "Nederlands"),
    ITALIAN("it", "Italiano");

    companion object {
        fun current(): AppLanguage {
            val tags = AppCompatDelegate.getApplicationLocales().toLanguageTags().lowercase()
            if (tags.isBlank()) return SYSTEM
            return entries.firstOrNull { it.tag.isNotEmpty() && tags.startsWith(it.tag) } ?: SYSTEM
        }

        fun apply(language: AppLanguage) {
            val locales = if (language.tag.isEmpty()) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(language.tag)
            }
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }
}
