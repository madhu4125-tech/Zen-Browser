package app.zenbrowser.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zenbrowser.android.data.BrowserPreferences
import app.zenbrowser.android.translation.ReaderArticle
import app.zenbrowser.android.ui.theme.EditorialSerifFamily
import app.zenbrowser.android.ui.theme.ReaderSepiaBg
import app.zenbrowser.android.ui.theme.ReaderSepiaText

@Composable
fun ReadingScreen(
    article: ReaderArticle?,
    translatedArticle: ReaderArticle?,
    showingTranslated: Boolean,
    languageTag: String?,
    isLoading: Boolean,
    preferences: BrowserPreferences,
    onToggleTranslation: () -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onLineHeightChange: (Float) -> Unit,
    onWarmPaperToggle: (Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showControls by remember { mutableStateOf(false) }

    val bgColor = if (preferences.readingWarmPaper) ReaderSepiaBg else MaterialTheme.colorScheme.background
    val textColor = if (preferences.readingWarmPaper) ReaderSepiaText else MaterialTheme.colorScheme.onBackground
    val mutedColor = if (preferences.readingWarmPaper) ReaderSepiaText.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurfaceVariant
    val activeArticle = if (showingTranslated && translatedArticle != null) translatedArticle else article

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Minimal reader top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("reader_back_button")) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to webpage",
                    tint = textColor
                )
            }
            Text(
                text = "Reading mode",
                style = MaterialTheme.typography.titleMedium,
                color = mutedColor,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onToggleTranslation,
                modifier = Modifier.testTag("reader_translate_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Translate,
                    contentDescription = "Toggle translation",
                    tint = if (showingTranslated) MaterialTheme.colorScheme.tertiary else textColor
                )
            }
            IconButton(
                onClick = { showControls = !showControls },
                modifier = Modifier.testTag("reader_typography_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.FormatSize,
                    contentDescription = "Adjust typography",
                    tint = textColor
                )
            }
        }

        AnimatedVisibility(visible = showControls) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Text size", style = MaterialTheme.typography.labelLarge)
                        Text("${preferences.readingFontSizeSp.toInt()} sp", style = MaterialTheme.typography.bodySmall)
                    }
                    Slider(
                        value = preferences.readingFontSizeSp,
                        onValueChange = onFontSizeChange,
                        valueRange = 14f..26f
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Line spacing", style = MaterialTheme.typography.labelLarge)
                        Text(String.format("%.2fx", preferences.readingLineHeightMultiplier), style = MaterialTheme.typography.bodySmall)
                    }
                    Slider(
                        value = preferences.readingLineHeightMultiplier,
                        onValueChange = onLineHeightChange,
                        valueRange = 1.3f..2.1f
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Warm sepia paper", style = MaterialTheme.typography.labelLarge)
                        Switch(
                            checked = preferences.readingWarmPaper,
                            onCheckedChange = onWarmPaperToggle
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = textColor.copy(alpha = 0.08f))

        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            when {
                isLoading -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Extracting article…", style = MaterialTheme.typography.bodyMedium, color = mutedColor)
                    }
                }

                activeArticle == null || activeArticle.paragraphs.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("No article detected", style = MaterialTheme.typography.headlineMedium, color = textColor)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "This page may not contain long-form readable text.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = mutedColor
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        TextButton(onClick = onBack) { Text("Return to webpage") }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 640.dp),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = activeArticle.siteName.uppercase(),
                                        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.2.sp),
                                        color = mutedColor
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("·", color = mutedColor)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "${activeArticle.estimatedMinutes} min read",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = mutedColor
                                    )
                                }
                                Text(
                                    text = activeArticle.title,
                                    style = MaterialTheme.typography.headlineLarge.copy(
                                        fontFamily = EditorialSerifFamily,
                                        fontSize = (preferences.readingFontSizeSp + 10f).sp,
                                        lineHeight = ((preferences.readingFontSizeSp + 10f) * 1.22f).sp
                                    ),
                                    color = textColor
                                )
                                if (activeArticle.byline.isNotBlank()) {
                                    Text(
                                        text = activeArticle.byline,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = mutedColor
                                    )
                                }
                                if (languageTag != null) {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = MaterialTheme.colorScheme.tertiaryContainer
                                    ) {
                                        Text(
                                            text = if (showingTranslated) "Translated to English · Tap icon for original"
                                            else "Original language: ${languageTag.uppercase()}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    modifier = Modifier.padding(top = 8.dp),
                                    color = textColor.copy(alpha = 0.12f)
                                )
                            }
                        }

                        items(activeArticle.paragraphs) { block ->
                            val size = preferences.readingFontSizeSp
                            val lineHeight = (size * preferences.readingLineHeightMultiplier).sp
                            when (block.type) {
                                "h2" -> Text(
                                    text = block.text,
                                    style = MaterialTheme.typography.headlineMedium.copy(
                                        fontFamily = EditorialSerifFamily,
                                        fontSize = (size + 4f).sp
                                    ),
                                    color = textColor
                                )
                                "h3" -> Text(
                                    text = block.text,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontFamily = EditorialSerifFamily,
                                        fontSize = (size + 2f).sp
                                    ),
                                    color = textColor
                                )
                                "blockquote" -> Text(
                                    text = block.text,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontFamily = EditorialSerifFamily,
                                        fontStyle = FontStyle.Italic,
                                        fontSize = size.sp,
                                        lineHeight = lineHeight
                                    ),
                                    color = mutedColor,
                                    modifier = Modifier
                                        .drawBehind {
                                            drawLine(
                                                color = mutedColor.copy(alpha = 0.45f),
                                                start = Offset(0f, 0f),
                                                end = Offset(0f, this.size.height),
                                                strokeWidth = 6f
                                            )
                                        }
                                        .padding(start = 16.dp)
                                )
                                "li" -> Text(
                                    text = "•  ${block.text}",
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontFamily = EditorialSerifFamily,
                                        fontSize = size.sp,
                                        lineHeight = lineHeight
                                    ),
                                    color = textColor
                                )
                                else -> Text(
                                    text = block.text,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontFamily = EditorialSerifFamily,
                                        fontSize = size.sp,
                                        lineHeight = lineHeight
                                    ),
                                    color = textColor
                                )
                            }
                        }

                        item { Spacer(modifier = Modifier.height(40.dp)) }
                    }
                }
            }
        }
    }
}
