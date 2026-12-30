package com.newoether.agora.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R

@Composable
internal fun ChatBarFrame(
    searchActive: Boolean,
    allowSpatialTransitions: Boolean,
    content: @Composable RowScope.(Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 180.dp)
            // An expanded composer fills the screen and paints a background gradient across it, and
            // the Scaffold draws the bottom bar after the top one, so that fill would otherwise lie
            // over this bar's title and action capsules. The composer's own layer sits at 1f.
            .zIndex(1.5f)
            .background(
                Brush.verticalGradient(
                    0.0f to MaterialTheme.colorScheme.background.copy(alpha = 0.98f),
                    0.6f to MaterialTheme.colorScheme.background.copy(alpha = 0.80f),
                    1.0f to Color.Transparent
                )
            )
    ) {
        AnimatedContent(
            targetState = searchActive,
            transitionSpec = {
                val contentTransform = if (!allowSpatialTransitions) {
                    fadeIn(tween(360, easing = FastOutSlowInEasing))
                        .togetherWith(
                            fadeOut(tween(300, easing = FastOutSlowInEasing)),
                        )
                } else if (targetState) {
                    (
                        fadeIn(tween(400, easing = FastOutSlowInEasing)) +
                            scaleIn(
                                initialScale = 0.94f,
                                animationSpec = tween(400, easing = FastOutSlowInEasing),
                            )
                        ).togetherWith(
                        fadeOut(tween(300, easing = FastOutSlowInEasing)) +
                            scaleOut(
                                targetScale = 0.97f,
                                animationSpec = tween(300, easing = FastOutSlowInEasing),
                            )
                    )
                } else {
                    (
                        fadeIn(tween(360, easing = FastOutSlowInEasing)) +
                            scaleIn(
                                initialScale = 0.97f,
                                animationSpec = tween(360, easing = FastOutSlowInEasing),
                            )
                        ).togetherWith(
                        fadeOut(tween(320, easing = FastOutSlowInEasing)) +
                            scaleOut(
                                targetScale = 0.94f,
                                animationSpec = tween(320, easing = FastOutSlowInEasing),
                            )
                    )
                }
                contentTransform.using(SizeTransform(clip = false))
            },
            contentAlignment = Alignment.Center,
            label = "ChatTopBarSearchTransition",
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
                .height(chatTopBarCapsuleHeight),
        ) { targetSearchActive ->
            Row(
                modifier = Modifier
                    .fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                content(targetSearchActive)
            }
        }
    }
}

@Composable
internal fun ChatSearchCapsule(
    searchQuery: String,
    searchMatchIndex: Int,
    searchMatchCount: Int,
    searchFocusRequester: FocusRequester,
    onSearchDismiss: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchPrevious: () -> Unit,
    onSearchNext: () -> Unit,
) {
    ChatTopBarCapsule(
        modifier = Modifier.fillMaxSize(),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(5.dp))
            IconButton(
                onClick = onSearchDismiss,
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    modifier = Modifier.size(24.dp),
                )
            }
            BasicTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Search,
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(searchFocusRequester),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                stringResource(R.string.conversation_search_hint),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                    .copy(alpha = 0.6f),
                                maxLines = 1,
                            )
                        }
                        inner()
                    }
                },
            )
            Text(
                text = if (searchMatchCount == 0) {
                    "0/0"
                } else {
                    "${searchMatchIndex + 1}/$searchMatchCount"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            IconButton(
                enabled = searchMatchIndex > 0,
                onClick = onSearchPrevious,
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    Icons.Rounded.KeyboardArrowUp,
                    contentDescription = null,
                )
            }
            IconButton(
                enabled = searchMatchIndex >= 0 &&
                    searchMatchIndex < searchMatchCount - 1,
                onClick = onSearchNext,
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                )
            }
            Spacer(Modifier.width(5.dp))
        }
    }
}
