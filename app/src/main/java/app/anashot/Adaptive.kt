package app.anashot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class FormFactor {
    /** Portrait phones (< 600dp width): 1-hand bottom glass dock, stacked league cards, bottom sheets. */
    COMPACT,

    /** Foldables unfolded, landscape phones, small portrait tablets (600..839dp): start glass rail, 2-col grids, side drawers. */
    MEDIUM,

    /** Tablets, landscape foldables, Chromebooks, DeX (>= 840dp): expanded sidebar/rail, bento stage, 2-3 col grids, side drawers. */
    EXPANDED,

    /** 10-foot Android TV & Google TV: D-pad focus rings, overscan margins, top command bar, couch typography. */
    TV
}

@Immutable
internal data class WindowMetrics(
    val formFactor: FormFactor,
    val widthDp: Int,
    val heightDp: Int
) {
    val isTv: Boolean get() = formFactor == FormFactor.TV
    val isCompact: Boolean get() = formFactor == FormFactor.COMPACT
    val isMedium: Boolean get() = formFactor == FormFactor.MEDIUM
    val isExpanded: Boolean get() = formFactor == FormFactor.EXPANDED
    val isTabletOrWide: Boolean get() = formFactor == FormFactor.MEDIUM || formFactor == FormFactor.EXPANDED
    val isLandscape: Boolean get() = widthDp > heightDp

    /** Show persistent start navigation rail/sidebar instead of floating bottom dock. */
    val useNavigationRail: Boolean get() = formFactor == FormFactor.MEDIUM || formFactor == FormFactor.EXPANDED

    /** Wide enough for full labeled sidebar instead of compact icon rail. */
    val useExpandedSidebar: Boolean get() = formFactor == FormFactor.EXPANDED && widthDp >= 1020

    /** Wide enough to pair the Featured Hero alongside a Live/Up-Next spotlight column. */
    val useSplitHeroStage: Boolean get() = formFactor == FormFactor.EXPANDED && widthDp >= 960

    /** Open sheets as docked/floating side inspector drawers rather than bottom sheets. */
    val useSideSheet: Boolean get() = formFactor != FormFactor.COMPACT

    val horizontalPadding: Dp
        get() = when (formFactor) {
            FormFactor.TV -> 38.dp
            FormFactor.EXPANDED -> 26.dp
            FormFactor.MEDIUM -> 20.dp
            FormFactor.COMPACT -> 16.dp
        }

    val matchGridColumns: Int
        get() = when {
            formFactor == FormFactor.TV -> 3
            widthDp >= 1180 -> 3
            formFactor == FormFactor.EXPANDED || formFactor == FormFactor.MEDIUM -> 2
            else -> 1
        }

    val channelGridMinCell: Dp
        get() = when (formFactor) {
            FormFactor.TV -> 236.dp
            FormFactor.EXPANDED -> 224.dp
            FormFactor.MEDIUM -> 206.dp
            FormFactor.COMPACT -> 168.dp
        }

    val channelRailCardWidth: Dp
        get() = when (formFactor) {
            FormFactor.TV -> 236.dp
            FormFactor.EXPANDED -> 226.dp
            FormFactor.MEDIUM -> 212.dp
            FormFactor.COMPACT -> 200.dp
        }
}

internal val LocalWindowMetrics = compositionLocalOf {
    WindowMetrics(formFactor = FormFactor.COMPACT, widthDp = 390, heightDp = 844)
}

@Composable
internal fun rememberWindowMetrics(tv: Boolean): WindowMetrics {
    val configuration = LocalConfiguration.current
    val w = configuration.screenWidthDp.coerceAtLeast(320)
    val h = configuration.screenHeightDp.coerceAtLeast(320)
    val factor = when {
        tv -> FormFactor.TV
        w >= 840 -> FormFactor.EXPANDED
        w >= 600 -> FormFactor.MEDIUM
        else -> FormFactor.COMPACT
    }
    return WindowMetrics(formFactor = factor, widthDp = w, heightDp = h)
}
