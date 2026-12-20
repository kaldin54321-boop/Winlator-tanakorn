package com.winlator.contentdialog

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.Window
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.winlator.R
import com.winlator.ui.theme.AppThemeState
import com.winlator.ui.theme.WinlatorTheme

private data class LinkSegment(
    val text: String,
    val url: String? = null,
)

/** Branded link rendered as a filled button with the service's icon + color. */
private data class BrandLink(
    val label: String,
    val url: String,
    val iconRes: Int,
    val brandColor: ComposeColor,
    val onBrandColor: ComposeColor = ComposeColor.White,
)

private data class LinkLine(
    val segments: List<LinkSegment>,
) {
    constructor(
        prefix: String,
        linkText: String? = null,
        url: String? = null,
        suffix: String = "",
    ) : this(
        buildList {
            if (prefix.isNotEmpty()) add(LinkSegment(prefix))
            if (linkText != null && url != null) add(LinkSegment(linkText, url))
            if (suffix.isNotEmpty()) add(LinkSegment(suffix))
        },
    )
}

/**
 * About dialog rebuilt in Compose.
 *
 * Content is identical to the legacy HTML version (same strings and URLs);
 * links open in the browser exactly as the old LinkMovementMethod links did.
 */
class AboutDialog(context: Context) : Dialog(context) {

    private var composeView: ComposeView? = null

    init {
        AppThemeState.init(context.applicationContext)

        val versionName = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        }
        catch (e: PackageManager.NameNotFoundException) {
            ""
        }

        val creatorLine1 = context.getString(R.string.about_creator_line1)
        val parsedCreatorLine1 = parseHtmlLinkLine(creatorLine1)
        val creatorLines = listOfNotNull(
            parsedCreatorLine1,
            LinkLine(context.getString(R.string.about_creator_line2)),
        )

        val socialLinks = listOf(
            BrandLink(
                label = context.getString(R.string.about_youtube),
                url = "https://www.youtube.com/@frostappsandgames",
                iconRes = R.drawable.icon_youtube,
                brandColor = ComposeColor(0xFFFF0000),
            ),
            BrandLink(
                label = context.getString(R.string.about_discord),
                url = "https://discord.gg/Q74CNHJnq2",
                iconRes = R.drawable.icon_discord,
                brandColor = ComposeColor(0xFF5865F2),
            ),
        )

        val supportLinks = listOf(
            BrandLink(
                label = context.getString(R.string.about_paypal),
                url = "https://paypal.me/MUHAMMADINISMAIL",
                iconRes = R.drawable.icon_paypal,
                brandColor = ComposeColor(0xFF0070BA),
            ),
            BrandLink(
                label = context.getString(R.string.about_kofi),
                url = "https://ko-fi.com/haikalmanheem",
                iconRes = R.drawable.icon_kofi,
                brandColor = ComposeColor(0xFF29ABE0),
            ),
            BrandLink(
                label = context.getString(R.string.about_buymeacoffee),
                url = "https://buymeacoffee.com/kaltanakorn",
                iconRes = R.drawable.icon_buymeacoffee,
                brandColor = ComposeColor(0xFFFFDD00),
                onBrandColor = ComposeColor.Black,
            ),
        )

        val creditLines = listOf(
            parseHtmlLinkLine(context.getString(R.string.about_credits_special_thanks)),
            LinkLine(
                prefix = context.getString(R.string.about_credits_glibc) + " (",
                linkText = "Termux Pacman",
                url = "https://github.com/termux-pacman/glibc-packages",
                suffix = ")",
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_dgvoodoo) + " (",
                linkText = "dgVoodoo2",
                url = "https://dege.freeweb.hu/dgVoodoo2",
                suffix = ")",
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_vegas) + " (",
                linkText = "isygold",
                url = "https://github.com/isygold/vegas-releases",
                suffix = ")",
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_wine) + " (",
                linkText = "winehq.org",
                url = "https://www.winehq.org",
                suffix = ")",
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_box86_box64) + " ",
                linkText = "ptitseb",
                url = "https://github.com/ptitSeb",
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_game_stores) + " (",
                linkText = "The412Banner",
                url = "https://github.com/The412Banner",
                suffix = ")",
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_mesa) + " (",
                linkText = "mesa3d.org",
                url = "https://www.mesa3d.org",
                suffix = ")",
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_dxvk) + " (",
                linkText = "github.com/doitsujin/dxvk",
                url = "https://github.com/doitsujin/dxvk",
                suffix = ")",
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_vkd3d) + " (",
                linkText = "gitlab.winehq.org/wine/vkd3d",
                url = "https://gitlab.winehq.org/wine/vkd3d",
                suffix = ")",
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_cnc_ddraw) + " (",
                linkText = "github.com/FunkyFr3sh/cnc-ddraw",
                url = "https://github.com/FunkyFr3sh/cnc-ddraw",
                suffix = ")",
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_wrapper_mali) + " (",
                linkText = "github.com/leegao/bionic-vulkan-wrapper",
                url = "https://github.com/leegao/bionic-vulkan-wrapper",
                suffix = ") " + context.getString(R.string.about_credits_wrapper_mali_vortek),
            ),
            LinkLine(
                prefix = context.getString(R.string.about_credits_panvk_g57) + " (",
                linkText = "github.com/FristOneRR/FristOneRR-Panvk-Driver",
                url = "https://github.com/FristOneRR/FristOneRR-Panvk-Driver",
                suffix = ")",
            ),
        )

        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = ComposeView(context)
        composeView = view
        setContentView(view)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (context is androidx.activity.ComponentActivity) {
            com.winlator.ui.DialogComposeOwners.bind(view, context, window)
        }
        view.setContent {
            WinlatorTheme(christmasDecoration = false) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    AboutContent(
                        versionName = versionName,
                        creatorLines = creatorLines,
                        socialLinks = socialLinks,
                        supportDescription = context.getString(R.string.about_support_description),
                        supportLinks = supportLinks,
                        creditLines = creditLines,
                        onOkClick = { dismiss() },
                    )
                }
            }
        }
    }

    override fun dismiss() {
        composeView?.disposeComposition()
        super.dismiss()
    }

    /** Splits a localized HTML-containing string into text/link segments. */
    private fun parseHtmlLinkLine(html: String): LinkLine {
        // Runtime strings may lose the quotes around the URL (resource
        // processing), so don't require them; strip any stray tags on failure
        // so raw markup never shows in the dialog.
        val anchorRegex = Regex("<a\\s+href=\"?([^\"\\s>]+)\"?>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        if (!anchorRegex.containsMatchIn(html)) {
            return LinkLine(html.replace(Regex("<[^>]+>"), ""))
        }
        val segments = mutableListOf<LinkSegment>()
        var lastEnd = 0
        for (match in anchorRegex.findAll(html)) {
            if (match.range.first > lastEnd) {
                segments.add(LinkSegment(html.substring(lastEnd, match.range.first)))
            }
            segments.add(LinkSegment(match.groupValues[2], match.groupValues[1]))
            lastEnd = match.range.last + 1
        }
        if (lastEnd < html.length) {
            segments.add(LinkSegment(html.substring(lastEnd)))
        }
        return LinkLine(segments)
    }
}

@Composable
private fun AboutContent(
    versionName: String,
    creatorLines: List<LinkLine>,
    socialLinks: List<BrandLink>,
    supportDescription: String,
    supportLinks: List<BrandLink>,
    creditLines: List<LinkLine>,
    onOkClick: () -> Unit = {},
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .widthIn(max = 360.dp)
            .heightIn(max = 560.dp)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Image(
                painter = painterResource(R.mipmap.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(100.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.app_name),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.version) + " " + versionName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.about_main_website),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.clickable {
                    openUrl(context, "https://winlator-frost.tanakorn-website.workers.dev/en")
                },
            )
        }

        Spacer(Modifier.height(16.dp))
        AboutCard(title = stringResource(R.string.about_creator)) {
            creatorLines.forEach { line -> LinkLineView(line) }
        }
        Spacer(Modifier.height(12.dp))
        AboutCard(title = stringResource(R.string.about_social_links)) {
            BrandLinkRows(socialLinks)
        }
        Spacer(Modifier.height(12.dp))
        AboutCard(title = stringResource(R.string.about_donate)) {
            Text(
                text = supportDescription,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            BrandLinkRows(supportLinks)
        }
        Spacer(Modifier.height(12.dp))
        AboutCard(title = stringResource(R.string.credits_and_third_party_apps)) {
            creditLines.forEachIndexed { index, line ->
                if (index > 0) Spacer(Modifier.height(10.dp))
                LinkLineView(line)
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Button(onClick = onOkClick) {
                Text(stringResource(R.string.ok))
            }
        }
    }
}

/** Two branded buttons per row; a trailing odd button spans the full width. */
@Composable
private fun BrandLinkRows(links: List<BrandLink>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        links.chunked(2).forEach { rowLinks ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowLinks.forEach { link ->
                    BrandLinkButton(link, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun BrandLinkButton(link: BrandLink, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Button(
        onClick = { openUrl(context, link.url) },
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = link.brandColor,
            contentColor = link.onBrandColor,
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
    ) {
        Icon(
            painter = painterResource(link.iconRes),
            contentDescription = null,
            tint = link.onBrandColor,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = link.label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun AboutCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun LinkLineView(line: LinkLine) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    // Single annotated text: keeps prefix/link/suffix on one baseline and
    // wraps naturally, instead of misaligned segmented FlowRow children.
    val annotated = androidx.compose.ui.text.buildAnnotatedString {
        for (segment in line.segments) {
            if (segment.url != null) {
                pushStringAnnotation("URL", segment.url)
                withStyle(
                    androidx.compose.ui.text.SpanStyle(
                        color = colors.primary,
                        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                    ),
                ) {
                    append(segment.text)
                }
                pop()
            }
            else {
                append(segment.text)
            }
        }
    }
    androidx.compose.foundation.text.ClickableText(
        text = annotated,
        style = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
        onClick = { offset ->
            annotated.getStringAnnotations("URL", offset, offset)
                .firstOrNull()?.let { openUrl(context, it.item) }
        },
    )
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
    catch (e: Exception) {
    }
}
