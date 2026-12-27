package com.safir.iptv.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.safir.iptv.domain.model.Channel
import com.safir.iptv.domain.model.ContinueItem
import com.safir.iptv.domain.model.FAVORITES_CATEGORY_ID
import com.safir.iptv.domain.model.Program
import com.safir.iptv.domain.model.RECENT_CATEGORY_ID
import com.safir.iptv.ui.components.alsoTappable
import com.safir.iptv.ui.i18n.LocalStrings
import com.safir.iptv.ui.theme.Brand
import com.safir.iptv.util.asClock
import com.safir.iptv.util.cleanVodTitle

/**
 * Die moderne Startseite.
 *
 * Oben groß, womit man fast immer weitermachen will: der zuletzt gesehene
 * Sender, ein Druck auf OK und er läuft. Daneben zwei kurze Wege (Multiview,
 * was läuft jetzt). Darunter angefangene Filme, Lieblingssender und zuletzt
 * gesehene Sender — leere Reihen erscheinen gar nicht.
 *
 * Die Größen richten sich nach der Höhe: ein Handy im Querformat hat kaum
 * 400 dp, dort wird alles kleiner und die Seite rollt, statt abzuschneiden.
 */
@Composable
fun ModernHome(
    last: Channel?,
    lastNow: Program?,
    continueItems: List<ContinueItem>,
    favoriteChannels: List<Channel>,
    recent: List<Channel>,
    onPlayChannel: (Channel, String) -> Unit,
    onResume: (ContinueItem) -> Unit,
    onOpenLive: () -> Unit,
    onOpenMultiview: () -> Unit,
    onOpenGuide: () -> Unit,
    firstFocus: FocusRequester,
    modifier: Modifier = Modifier
) {
    val t = LocalStrings.current
    BoxWithConstraints(modifier) {
        val compact = maxHeight < 420.dp
        val side = if (compact) 20.dp else 48.dp
        val poster = if (compact) 84.dp else 118.dp
        val channelWidth = if (compact) 124.dp else 164.dp
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = side, end = side, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 22.dp)
        ) {
            // ------------------------------------------------------ Einstieg
            Row(
                Modifier.fillMaxWidth().height(if (compact) 156.dp else 236.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brand.Surface)
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .width(if (compact) 190.dp else 320.dp)
                            .background(Brush.linearGradient(listOf(Color(0xFF1B2A44), Color(0xFF15203A)))),
                        contentAlignment = Alignment.Center
                    ) {
                        if (last != null) {
                            LogoOrInitials(
                                last,
                                if (compact) 30.sp else 44.sp,
                                Color(0xFFC9D6F2),
                                if (compact) 26.dp else 44.dp
                            )
                            Text(
                                text = "LIVE",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(12.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color(0xFFD92D3A))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        } else {
                            Icon(
                                Icons.Default.LiveTv,
                                contentDescription = null,
                                tint = Color(0xFFC9D6F2),
                                modifier = Modifier.size(if (compact) 48.dp else 72.dp)
                            )
                        }
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = if (compact) 16.dp else 26.dp, vertical = if (compact) 14.dp else 22.dp)
                    ) {
                        Text(
                            text = (if (last != null) t.recentlyWatched else t.liveTv).uppercase(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Brand.TextSecondary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = last?.let { cleanVodTitle(it.name).ifBlank { it.name } } ?: t.liveTv,
                            fontSize = if (compact) 22.sp else 32.sp,
                            fontWeight = FontWeight.Black,
                            color = Brand.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when {
                                last == null -> t.liveTvCaption
                                lastNow != null -> "${t.now}: ${lastNow.title} · ${lastNow.endMs.asClock()}"
                                else -> last.categoryName
                            },
                            fontSize = if (compact) 13.sp else 15.sp,
                            color = Brand.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            HomeButton(
                                label = if (last != null) t.vod.continueWatching else t.liveTv,
                                icon = Icons.Default.PlayArrow,
                                primary = true,
                                onClick = { if (last != null) onPlayChannel(last, RECENT_CATEGORY_ID) else onOpenLive() },
                                modifier = Modifier.focusRequester(firstFocus)
                            )
                            if (last != null) {
                                HomeButton(label = t.allChannels, icon = null, primary = false, onClick = onOpenLive)
                            }
                        }
                    }
                }
                Column(
                    Modifier.width(if (compact) 200.dp else 280.dp).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QuickCard(Icons.Default.GridView, t.multiview.title, t.home2.multiviewHint, onOpenMultiview, Modifier.weight(1f))
                    QuickCard(Icons.Default.DateRange, t.home2.nowOn, t.home2.nowOnHint, onOpenGuide, Modifier.weight(1f))
                }
            }

            // -------------------------------------------------------- Reihen
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                if (continueItems.isNotEmpty()) {
                    Column(Modifier.width(poster * 3 + 24.dp)) {
                        RowTitle(t.vod.continueWatching)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            itemsIndexed(continueItems, key = { _, it -> it.key }) { _, item ->
                                PosterCard(
                                    title = cleanVodTitle(item.title),
                                    subtitle = item.subtitle,
                                    posterUrl = item.posterUrl,
                                    progress = item.progress,
                                    width = poster,
                                    onClick = { onResume(item) }
                                )
                            }
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (favoriteChannels.isNotEmpty()) {
                        Column {
                            RowTitle(t.vod.favoriteChannels)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                itemsIndexed(favoriteChannels, key = { _, it -> "f" + it.id }) { _, channel ->
                                    ChannelCard(channel, channelWidth, { onPlayChannel(channel, FAVORITES_CATEGORY_ID) })
                                }
                            }
                        }
                    }
                    if (recent.isNotEmpty()) {
                        Column {
                            RowTitle(t.recentlyWatched)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                itemsIndexed(recent, key = { _, it -> "r" + it.id }) { _, channel ->
                                    ChannelCard(channel, channelWidth, { onPlayChannel(channel, RECENT_CATEGORY_ID) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowTitle(title: String) {
    Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(4.dp)
                .height(16.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Brand.Accent)
        )
        Spacer(Modifier.width(8.dp))
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Brand.TextPrimary)
    }
}

/** Ein Knopf im Einstieg: orange der wichtigste, grau der zweite. */
@Composable
private fun HomeButton(
    label: String,
    icon: ImageVector?,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = onClick,
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) Brand.Accent else Brand.SurfaceHigh,
            focusedContainerColor = if (primary) Brand.Accent else Brand.TextPrimary,
            pressedContainerColor = Brand.AccentSoft,
            contentColor = if (primary) Brand.Background else Brand.TextPrimary,
            focusedContentColor = Brand.Background,
            pressedContentColor = Brand.Background
        ),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(border = BorderStroke(3.dp, Brand.AccentSoft), shape = shape)
        ),
        modifier = modifier.alsoTappable(onClick)
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** Ein kurzer Weg neben dem Einstieg: Symbol, Name, ein Satz. */
@Composable
private fun QuickCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        onClick = onClick,
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Brand.Surface,
            focusedContainerColor = Brand.Accent,
            pressedContainerColor = Brand.Accent,
            contentColor = Brand.TextPrimary,
            focusedContentColor = Brand.Background,
            pressedContentColor = Brand.Background
        ),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
        modifier = modifier.fillMaxWidth().alsoTappable(onClick)
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Ein Film oder eine Serie: Cover, Titel darunter, bei Angefangenem ein Balken. */
@Composable
private fun PosterCard(
    title: String,
    subtitle: String,
    posterUrl: String?,
    progress: Float?,
    width: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.width(width)) {
        Surface(
            onClick = onClick,
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Brand.SurfaceHigh,
                focusedContainerColor = Brand.SurfaceHigh,
                pressedContainerColor = Brand.SurfaceHigh
            ),
            shape = ClickableSurfaceDefaults.shape(shape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = Border(border = BorderStroke(3.dp, Brand.Accent), shape = shape)
            ),
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f).alsoTappable(onClick)
        ) {
            Box(Modifier.fillMaxSize()) {
                // Der Titel steht hinter dem Bild: fehlt das Cover, ist er zu lesen.
                Text(
                    title,
                    fontSize = 11.sp,
                    color = Brand.TextSecondary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(8.dp)
                )
                if (!posterUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = posterUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (progress != null && progress > 0f) {
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(4.dp)
                            .background(Color.Black.copy(alpha = 0.6f))
                    ) {
                        Box(
                            Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progress.coerceIn(0.03f, 1f))
                                .background(Brand.Accent)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = Brand.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle.isNotBlank()) {
            Text(
                subtitle,
                fontSize = 10.sp,
                color = Brand.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Ein Sender: Logo auf hellem Grund, darunter der Name. */
@Composable
private fun ChannelCard(
    channel: Channel,
    width: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(10.dp)
    Column(modifier.width(width)) {
        Surface(
            onClick = onClick,
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Brand.SurfaceHigh,
                focusedContainerColor = Brand.SurfaceHigh,
                pressedContainerColor = Brand.SurfaceHigh
            ),
            shape = ClickableSurfaceDefaults.shape(shape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = Border(border = BorderStroke(3.dp, Brand.Accent), shape = shape)
            ),
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).alsoTappable(onClick)
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(listOf(Brand.SurfaceHigh, Brand.Surface))
                    ),
                contentAlignment = Alignment.Center
            ) {
                LogoOrInitials(channel, 22.sp, Brand.TextSecondary, 10.dp)
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            // „[DE] ZDF HD“ → „ZDF HD“: das Land steht in jeder Karte gleich da.
            cleanVodTitle(channel.name).ifBlank { channel.name },
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = Brand.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Das Senderlogo — oder, solange es fehlt oder nicht lädt, das Kürzel des
 * Senders. Nie beides übereinander: das Kürzel verschwindet, sobald das Logo da ist.
 */
@Composable
private fun LogoOrInitials(channel: Channel, size: TextUnit, color: Color, inset: Dp) {
    var loaded by remember(channel.logoUrl) { mutableStateOf(false) }
    if (!loaded) {
        Text(text = initialsOf(channel.name), fontSize = size, fontWeight = FontWeight.Black, color = color)
    }
    if (!channel.logoUrl.isNullOrBlank()) {
        AsyncImage(
            model = channel.logoUrl,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            onSuccess = { loaded = true },
            onError = { loaded = false },
            modifier = Modifier.fillMaxSize().padding(inset)
        )
    }
}

/** „DE - RTL CRIME HD“ → „RC“: ohne Länderkürzel und Qualitätsangaben. */
private fun initialsOf(name: String): String {
    val noise = setOf("HD", "FHD", "UHD", "SD", "4K", "HEVC", "H265", "TV")
    val words = name
        .replace(Regex("""^\s*(\[[^\]]*]|\|[^|]*\||[A-Z]{2,3}\s*[-:|])\s*"""), "")
        .split(Regex("""[\s\-_.|:]+"""))
        .filter { it.isNotBlank() && it.uppercase() !in noise }
    return when {
        words.isEmpty() -> name.take(2).uppercase()
        words.size == 1 -> words[0].take(3).uppercase()
        else -> (words[0].take(1) + words[1].take(1)).uppercase()
    }
}
