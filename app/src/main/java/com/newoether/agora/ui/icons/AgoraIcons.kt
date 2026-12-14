package com.newoether.agora.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/*
 * Hand-drawn pair for local (on-device) models and the model-search method.
 *
 * Model Search keeps the settings-list geometry:
 *
 *  1. Material Rounded `layers`, scaled 0.85 and translated by (-2.407, 3.634) so the
 *     second element has room at the top right.
 *  2. The `Icons.Rounded.ManageSearch` lens, shifted down by 2.5 so its handle tip lands on
 *     the layers' bottom edge (21.09): circle of radius 5 centred at (14, 13.5).
 *
 * The local-model icon is built the other way round: `layers` at full size, no scale and
 * no offset, plus a badge centred at (19, 19) in the bottom-right corner: a solid radius-4
 * disc with a downward arrow punched out of it.
 *
 * In both icons a moat is clipped out of the layers so the second element keeps a 2dp gap:
 * radius 7 around the radius-5 lens of Model Search, radius 6 around the radius-4 badge of the
 * local model.
 */

private const val LAYERS_PATH =
    "M12.6 18.06c-.36.28-.87.28-1.23 0l-6.15-4.78c-.36-.28-.86-.28-1.22 0-.51.4-.51 1.17 0 " +
        "1.57l6.76 5.26c.72.56 1.73.56 2.46 0l6.76-5.26c.51-.4.51-1.17 0-1.57l-.01-.01c-.36-.28" +
        "-.86-.28-1.22 0l-6.15 4.79zm.63-3.02l6.76-5.26c.51-.4.51-1.18 0-1.58l-6.76-5.26c-.72" +
        "-.56-1.73-.56-2.46 0L4.01 8.21c-.51.4-.51 1.18 0 1.58l6.76 5.26c.72.56 1.74.56 2.46-.01z"

private const val LENS_PATH =
    "M19.88,18.29l-3.12-3.12c-0.86,0.56-1.89,0.88-3,0.82 " +
        "c-2.37-0.11-4.4-1.96-4.72-4.31C8.6,8.33,11.49,5.5,14.87,6.07c1.95,0.33,3.57,1.85,4," +
        "3.78c0.33,1.46,0.01,2.82-0.7,3.9l3.13,3.13 " +
        "c0.39,0.39,0.39,1.02,0,1.41l0,0C20.91,18.68,20.27,18.68,19.88,18.29z M17,11c0-1.65" +
        "-1.35-3-3-3s-3,1.35-3,3s1.35,3,3,3 S17,12.65,17,11z"

/**
 * Full-canvas rectangle with a reversed circle punched out, filled with the non-zero rule.
 * Clipping the layers with this keeps the moat without a mask, which `ImageVector` cannot
 * express. Centre and radius are per icon, so one shape can keep its own gap.
 */
private fun moatClipPath(centerX: Float, centerY: Float, radius: Float): String {
    val left = centerX - radius
    val right = centerX + radius
    return "M0 0H24V24H0Z" +
        "M$right ${centerY}A$radius $radius 0 1 0 $left ${centerY}A$radius $radius 0 1 0 $right ${centerY}Z"
}

/** Solid disc at (19, 19) with the download arrow punched out of it. */
private const val LOCAL_BADGE_PATH =
    "M23 19A4 4 0 1 1 15 19A4 4 0 1 1 23 19Z" +
        "M18.2 17H19.8V18.6H21L19 21.4L17 18.6H18.2Z"

private const val LAYERS_SCALE = 0.85f
private const val LAYERS_TRANSLATION_X = -2.407f
private const val LAYERS_TRANSLATION_Y = 3.634f

private fun modelIcon(
    name: String,
    moatCenterX: Float,
    moatCenterY: Float,
    moatRadius: Float,
    layersScaled: Boolean,
    secondElementPath: String,
    secondElementFill: PathFillType,
    secondElementOffsetY: Float = 0f,
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    group(
        clipPathData = addPathNodes(
            moatClipPath(moatCenterX, moatCenterY + secondElementOffsetY, moatRadius)
        )
    ) {
        if (layersScaled) {
            group(
                scaleX = LAYERS_SCALE,
                scaleY = LAYERS_SCALE,
                translationX = LAYERS_TRANSLATION_X,
                translationY = LAYERS_TRANSLATION_Y,
            ) {
                addPath(pathData = addPathNodes(LAYERS_PATH), fill = SolidColor(Color.Black))
            }
        } else {
            addPath(pathData = addPathNodes(LAYERS_PATH), fill = SolidColor(Color.Black))
        }
    }
    group(translationY = secondElementOffsetY) {
        addPath(
            pathData = addPathNodes(secondElementPath),
            pathFillType = secondElementFill,
            fill = SolidColor(Color.Black),
        )
    }
}.build()

/** Local (on-device) model, also used for the "import model" actions. */
internal val LocalModelIcon: ImageVector by lazy {
    modelIcon(
        name = "local_model",
        moatCenterX = 19f,
        moatCenterY = 19f,
        moatRadius = 6f,
        layersScaled = false,
        secondElementPath = LOCAL_BADGE_PATH,
        secondElementFill = PathFillType.EvenOdd,
    )
}

/** Model Search method; the lens is shared with `Icons.Rounded.ManageSearch`. */
internal val ModelSearchIcon: ImageVector by lazy {
    modelIcon(
        name = "model_search",
        moatCenterX = 14f,
        moatCenterY = 11f,
        moatRadius = 7f,
        layersScaled = true,
        secondElementPath = LENS_PATH,
        secondElementFill = PathFillType.NonZero,
        secondElementOffsetY = 2.5f,
    )
}

/**
 * Four vertical rounded-cap waveform bars (short, tallest, medium-tall, short), vertically
 * centred on the 24dp canvas for the Settings Voice hub entry.
 */
internal val VoiceWaveformIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "voice_waveform",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.4f,
            strokeLineCap = StrokeCap.Round,
        ) {
            // Bar 1 (left, short)
            moveTo(5.25f, 10.25f)
            verticalLineTo(13.75f)
            // Bar 2 (center-left, tallest)
            moveTo(9.75f, 5.2f)
            verticalLineTo(18.8f)
            // Bar 3 (center-right, medium-tall)
            moveTo(14.25f, 7.75f)
            verticalLineTo(16.25f)
            // Bar 4 (right, short)
            moveTo(18.75f, 10.75f)
            verticalLineTo(13.25f)
        }
    }.build()
}

/**
 * Vector counterpart of Agora's hand-drawn composer microphone (`ComposerMicGlyph`): hollow capsule
 * body ringed by a concentric cradle arc and a short stem, sized to match 24dp Material icons.
 */
internal val AgoraMicIcon: ImageVector by lazy {
    buildAgoraMicIcon(name = "agora_mic", filledBody = false)
}

/**
 * Solid-body variant of [AgoraMicIcon] for active settings rows, giving it the same visual weight
 * as filled Material Rounded icons while keeping the exact concentric cradle geometry.
 */
internal val AgoraMicFilledIcon: ImageVector by lazy {
    buildAgoraMicIcon(name = "agora_mic_filled", filledBody = true)
}

private fun buildAgoraMicIcon(name: String, filledBody: Boolean): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        if (filledBody) {
            // Solid capsule body: width 7.6 (8.2..15.8), height 12.0 (2.6..14.6), corner radius 3.8.
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 2.6f)
                arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 15.8f, 6.4f)
                verticalLineTo(10.8f)
                arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 8.2f, 10.8f)
                verticalLineTo(6.4f)
                arcTo(3.8f, 3.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 12f, 2.6f)
                close()
            }
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            if (!filledBody) {
                // Hollow capsule matching the exact outer silhouette (8.2..15.8 x 2.6..14.6).
                moveTo(12f, 3.6f)
                arcTo(2.8f, 2.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14.8f, 6.4f)
                verticalLineTo(10.8f)
                arcTo(2.8f, 2.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 9.2f, 10.8f)
                verticalLineTo(6.4f)
                arcTo(2.8f, 2.8f, 0f, isMoreThanHalf = false, isPositiveArc = true, 12f, 3.6f)
                close()
            }
            // Concentric cradle arc: center (12, 10.8), radius 6.7, 12deg..168deg.
            moveTo(18.554f, 12.193f)
            arcTo(6.7f, 6.7f, 0f, isMoreThanHalf = false, isPositiveArc = true, 5.446f, 12.193f)
            // Stem below cradle: (12, 17.5) to (12, 20.5) -> visual bottom 21.5.
            moveTo(12f, 17.5f)
            verticalLineTo(20.5f)
        }
    }.build()

// Material Symbols Outlined route, 24dp, weight 400, fill 0, grade 0.
internal val MessageRouteIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "route", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(6.18f, 19.83f)
            quadTo(5f, 18.65f, 5f, 17f)
            verticalLineTo(8.82f)
            quadTo(4.13f, 8.5f, 3.56f, 7.74f)
            quadTo(3f, 6.97f, 3f, 6f)
            quadTo(3f, 4.75f, 3.88f, 3.88f)
            reflectiveQuadTo(6f, 3f)
            reflectiveQuadTo(8.13f, 3.88f)
            reflectiveQuadTo(9f, 6f)
            quadTo(9f, 6.97f, 8.44f, 7.74f)
            reflectiveQuadTo(7f, 8.82f)
            verticalLineTo(17f)
            quadToRelative(0f, 0.82f, 0.59f, 1.41f)
            reflectiveQuadTo(9f, 19f)
            quadToRelative(0.83f, 0f, 1.41f, -0.59f)
            reflectiveQuadTo(11f, 17f)
            verticalLineTo(7f)
            quadTo(11f, 5.35f, 12.18f, 4.17f)
            reflectiveQuadTo(15f, 3f)
            reflectiveQuadToRelative(2.82f, 1.17f)
            reflectiveQuadTo(19f, 7f)
            verticalLineToRelative(8.17f)
            quadToRelative(0.88f, 0.33f, 1.44f, 1.09f)
            reflectiveQuadTo(21f, 18f)
            quadToRelative(0f, 1.25f, -0.88f, 2.13f)
            reflectiveQuadTo(18f, 21f)
            reflectiveQuadTo(15.88f, 20.13f)
            reflectiveQuadTo(15f, 18f)
            quadToRelative(0f, -0.98f, 0.56f, -1.75f)
            reflectiveQuadTo(17f, 15.18f)
            verticalLineTo(7f)
            quadTo(17f, 6.18f, 16.41f, 5.59f)
            reflectiveQuadTo(15f, 5f)
            reflectiveQuadTo(13.59f, 5.59f)
            quadTo(13f, 6.18f, 13f, 7f)
            verticalLineTo(17f)
            quadToRelative(0f, 1.65f, -1.17f, 2.82f)
            reflectiveQuadTo(9f, 21f)
            reflectiveQuadTo(6.18f, 19.83f)
            close()
            moveTo(6f, 7f)
            quadTo(6.43f, 7f, 6.71f, 6.71f)
            quadTo(7f, 6.43f, 7f, 6f)
            reflectiveQuadTo(6.71f, 5.29f)
            reflectiveQuadTo(6f, 5f)
            quadTo(5.58f, 5f, 5.29f, 5.29f)
            reflectiveQuadTo(5f, 6f)
            reflectiveQuadTo(5.29f, 6.71f)
            reflectiveQuadTo(6f, 7f)
            close()
            moveTo(18f, 19f)
            quadToRelative(0.43f, 0f, 0.71f, -0.29f)
            quadTo(19f, 18.43f, 19f, 18f)
            reflectiveQuadTo(18.71f, 17.29f)
            reflectiveQuadTo(18f, 17f)
            reflectiveQuadToRelative(-0.71f, 0.29f)
            reflectiveQuadTo(17f, 18f)
            reflectiveQuadToRelative(0.29f, 0.71f)
            reflectiveQuadTo(18f, 19f)
            close()
            moveTo(6f, 6f)
            close()
            moveTo(18f, 18f)
            close()
        }
    }.build()
}
