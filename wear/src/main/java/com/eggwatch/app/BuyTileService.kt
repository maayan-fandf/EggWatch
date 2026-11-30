package com.eggwatch.app

import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture

/**
 * The one-tap tile: a single button that opens [MainActivity] and buys right
 * away. Only the button is tappable, not the whole tile, so swiping between
 * tiles doesn't buy a ticket.
 */
class BuyTileService : TileService() {

    override fun onTileRequest(request: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        immediate(
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RESOURCES_VERSION)
                .setTileTimeline(Timeline.fromLayoutElement(layout()))
                .build()
        )

    override fun onTileResourcesRequest(
        request: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        immediate(
            ResourceBuilders.Resources.Builder()
                .setVersion(RESOURCES_VERSION)
                .addIdToImageMapping(
                    MASCOT,
                    ResourceBuilders.ImageResource.Builder()
                        .setAndroidResourceByResId(
                            ResourceBuilders.AndroidImageResourceByResId.Builder()
                                .setResourceId(com.eggwatch.shared.R.drawable.egg_mascot)
                                .build()
                        )
                        .build()
                )
                .build()
        )

    private fun layout(): LayoutElement {
        val buy = ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder()
                    .setPackageName(packageName)
                    .setClassName(MainActivity::class.java.name)
                    .addKeyToExtraMapping(
                        OneTap.EXTRA_TOKEN,
                        ActionBuilders.stringExtra(OneTap.token(this)),
                    )
                    .build()
            )
            .build()

        val button = LayoutElementBuilders.Box.Builder()
            .setWidth(dp(BUTTON_DP))
            .setHeight(dp(BUTTON_DP))
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(
                        ModifiersBuilders.Clickable.Builder().setId("buy").setOnClick(buy).build()
                    )
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(YELLOW))
                            .setCorner(
                                ModifiersBuilders.Corner.Builder().setRadius(dp(BUTTON_DP / 2)).build()
                            )
                            .build()
                    )
                    .setSemantics(
                        ModifiersBuilders.Semantics.Builder()
                            .setContentDescription(getString(R.string.tile_description))
                            .build()
                    )
                    .build()
            )
            .addContent(
                LayoutElementBuilders.Column.Builder()
                    .addContent(
                        LayoutElementBuilders.Image.Builder()
                            .setResourceId(MASCOT)
                            .setWidth(dp(MASCOT_DP))
                            .setHeight(dp(MASCOT_DP))
                            .build()
                    )
                    .addContent(text(getString(R.string.tile_buy), 22f, bold = true))
                    .addContent(text(getString(R.string.tile_light_rail), 13f, bold = false))
                    .build()
            )
            .build()

        return LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .addContent(button)
            .build()
    }

    private fun text(value: String, size: Float, bold: Boolean): LayoutElement =
        LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setFontStyle(
                LayoutElementBuilders.FontStyle.Builder()
                    .setSize(sp(size))
                    .setColor(argb(INK))
                    .setWeight(
                        if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD
                        else LayoutElementBuilders.FONT_WEIGHT_NORMAL
                    )
                    .build()
            )
            .build()

    private fun <T> immediate(value: T): ListenableFuture<T> =
        CallbackToFutureAdapter.getFuture { completer ->
            completer.set(value)
            "BuyTileService"
        }

    private companion object {
        // Change this whenever an image changes, or the watch keeps the old one.
        const val RESOURCES_VERSION = "2"
        const val MASCOT = "mascot"
        const val MASCOT_DP = 70f
        const val BUTTON_DP = 158f
        const val YELLOW = 0xFFFFC933.toInt()
        const val INK = 0xFF1A1400.toInt()
    }
}
