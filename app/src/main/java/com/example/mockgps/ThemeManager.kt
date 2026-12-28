package com.example.mockgps

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

data class AccentPalette(
    val primaryColor: Int,
    val headerStart: Int,
    val headerEnd: Int,
    val glassBgStart: Int,
    val glassBgCenter: Int,
    val glassBgEnd: Int
)

object ThemeManager {

    fun getAccentPalette(accentTheme: Int): AccentPalette {
        return when (accentTheme) {
            LocationStorage.ACCENT_EMERALD -> AccentPalette(
                primaryColor = Color.parseColor("#059669"),
                headerStart = Color.parseColor("#064E3B"),
                headerEnd = Color.parseColor("#10B981"),
                glassBgStart = Color.parseColor("#04120E"),
                glassBgCenter = Color.parseColor("#08261E"),
                glassBgEnd = Color.parseColor("#0B3B2E")
            )
            LocationStorage.ACCENT_PURPLE -> AccentPalette(
                primaryColor = Color.parseColor("#7C3AED"),
                headerStart = Color.parseColor("#3B0764"),
                headerEnd = Color.parseColor("#8B5CF6"),
                glassBgStart = Color.parseColor("#0B061A"),
                glassBgCenter = Color.parseColor("#1B1038"),
                glassBgEnd = Color.parseColor("#2A1454")
            )
            LocationStorage.ACCENT_AMBER -> AccentPalette(
                primaryColor = Color.parseColor("#D97706"),
                headerStart = Color.parseColor("#78350F"),
                headerEnd = Color.parseColor("#F59E0B"),
                glassBgStart = Color.parseColor("#140B04"),
                glassBgCenter = Color.parseColor("#291608"),
                glassBgEnd = Color.parseColor("#3D210B")
            )
            else -> AccentPalette(
                primaryColor = Color.parseColor("#2563EB"),
                headerStart = Color.parseColor("#0F172A"),
                headerEnd = Color.parseColor("#2563EB"),
                glassBgStart = Color.parseColor("#050A18"),
                glassBgCenter = Color.parseColor("#0F1B38"),
                glassBgEnd = Color.parseColor("#1B1440")
            )
        }
    }

    /**
     * Converts a user-facing transparency percentage (15..90) into an Android alpha byte (25..217).
     * Higher transparency % => lower alpha => more see-through glass.
     */
    fun transparencyPercentToCardAlpha(transparencyPercent: Int): Int {
        val clamped = transparencyPercent.coerceIn(15, 90)
        return ((100 - clamped) * 255 / 100).coerceIn(25, 220)
    }

    fun applyFullScreenTheme(
        activity: Activity,
        storage: LocationStorage,
        rootView: View,
        headerView: View? = null
    ) {
        val palette = getAccentPalette(storage.getAccentTheme())
        val isGlass = storage.isDarkGlassMode()

        // Status bar color
        activity.window.statusBarColor = if (isGlass) palette.glassBgStart else palette.headerStart

        // Root background
        if (isGlass) {
            val mesh = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(palette.glassBgStart, palette.glassBgCenter, palette.glassBgEnd)
            )
            rootView.background = mesh
        } else {
            rootView.setBackgroundColor(ContextCompat.getColor(activity, R.color.screen_background))
        }

        // Curved gradient header
        if (headerView != null) {
            val density = activity.resources.displayMetrics.density
            val radius = 26f * density
            val headerDrawable = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (isGlass) {
                    intArrayOf(
                        Color.argb(180, Color.red(palette.headerStart), Color.green(palette.headerStart), Color.blue(palette.headerStart)),
                        Color.argb(150, Color.red(palette.headerEnd), Color.green(palette.headerEnd), Color.blue(palette.headerEnd))
                    )
                } else {
                    intArrayOf(palette.headerStart, palette.headerEnd)
                }
            ).apply {
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, radius, radius, radius, radius)
            }
            headerView.background = headerDrawable
        }

        // Style all cards & buttons across the entire hierarchy
        val cardAlpha = transparencyPercentToCardAlpha(storage.getGlassTransparency())
        styleHierarchy(activity, rootView, palette, isGlass, cardAlpha)
    }

    fun styleCard(
        activity: Activity,
        card: MaterialCardView,
        storage: LocationStorage,
        isHighlightedActive: Boolean = false
    ) {
        val palette = getAccentPalette(storage.getAccentTheme())
        val isGlass = storage.isDarkGlassMode()
        val cardAlpha = transparencyPercentToCardAlpha(storage.getGlassTransparency())

        if (isHighlightedActive) {
            if (isGlass) {
                card.setCardBackgroundColor(Color.argb((cardAlpha + 35).coerceAtMost(230), 6, 78, 59))
                card.strokeColor = Color.parseColor("#34D399")
                card.cardElevation = 0f
            } else {
                card.setCardBackgroundColor(ContextCompat.getColor(activity, R.color.status_active_bg))
                card.strokeColor = ContextCompat.getColor(activity, R.color.status_active_stroke)
                card.cardElevation = 3f
            }
        } else {
            if (isGlass) {
                card.setCardBackgroundColor(Color.argb(cardAlpha, 22, 32, 52))
                card.strokeColor = Color.argb(90, 255, 255, 255)
                card.cardElevation = 0f
            } else {
                card.setCardBackgroundColor(ContextCompat.getColor(activity, R.color.card_surface))
                card.strokeColor = ContextCompat.getColor(activity, R.color.card_stroke)
                card.cardElevation = 3f
            }
        }
    }

    private fun styleHierarchy(
        activity: Activity,
        view: View,
        palette: AccentPalette,
        isGlass: Boolean,
        cardAlpha: Int
    ) {
        if (view is MaterialCardView) {
            if (view.id != R.id.cardStatus) {
                if (isGlass) {
                    view.setCardBackgroundColor(Color.argb(cardAlpha, 22, 32, 52))
                    view.strokeColor = Color.argb(85, 255, 255, 255)
                    view.cardElevation = 0f
                } else {
                    view.setCardBackgroundColor(ContextCompat.getColor(activity, R.color.card_surface))
                    view.strokeColor = ContextCompat.getColor(activity, R.color.card_stroke)
                }
            }
        } else if (view is MaterialButton) {
            val tag = view.tag?.toString().orEmpty()
            when (tag) {
                "accent_filled" -> {
                    view.backgroundTintList = ColorStateList.valueOf(palette.primaryColor)
                    view.setTextColor(Color.WHITE)
                }
                "accent_outlined" -> {
                    view.strokeColor = ColorStateList.valueOf(palette.primaryColor)
                    view.setTextColor(if (isGlass) Color.WHITE else palette.primaryColor)
                }
            }
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                styleHierarchy(activity, view.getChildAt(i), palette, isGlass, cardAlpha)
            }
        }
    }
}
