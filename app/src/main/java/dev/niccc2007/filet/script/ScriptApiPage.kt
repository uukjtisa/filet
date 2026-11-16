package dev.niccc2007.filet.script

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.ui.TextMatch
import dev.niccc2007.filet.ui.tabs.SectionRow
import dev.niccc2007.filet.ui.theme.Filet

/**
 * The API page: every call a script can make, grouped by table, from [ScriptApi] - the same list
 * the AI prompt and the editor's suggestions come from. Narrowed by the pane's search box.
 * Tapping a call copies its example.
 */
fun LazyListScope.scriptApiItems(vm: BrowserViewModel, query: String) {
    item(key = "api-intro") {
        val colors = Filet.colors
        Column(Modifier.padding(start = 15.dp, end = 15.dp, bottom = 8.dp)) {
            Text(
                "A script starts with its header, which is what you approve. Paths look like local:///storage/emulated/0/Download.",
                fontSize = 11.5.sp,
                color = colors.fg2,
                lineHeight = 16.sp,
            )
            Spacer(Modifier.height(6.dp))
            Code(HEADER_EXAMPLE)
        }
    }
    for ((table, about) in ScriptApi.TABLES) {
        val rows = ScriptApi.of(table).filter {
            query.isBlank() || TextMatch.matches(query, it.qualified) || TextMatch.matches(query, it.doc)
        }
        if (rows.isEmpty()) continue
        item(key = "api-head-$table") { SectionRow(if (table.isEmpty()) "Globals" else table) }
        if (query.isBlank()) {
            item(key = "api-about-$table") {
                Text(
                    about,
                    fontSize = 11.sp,
                    color = Filet.colors.fg3,
                    modifier = Modifier.padding(start = 15.dp, end = 15.dp, bottom = 6.dp),
                )
            }
        }
        items(rows, key = { "api-" + it.qualified }) { e -> ApiRow(e) { vm.copyText(e.example, "Example copied") } }
    }
    item(key = "api-std") {
        SectionRow("Standard Lua")
        Text(
"Standard Lua works, except io, os.execute, require and debug, which would get round the header.",
            fontSize = 11.sp,
            color = Filet.colors.fg3,
            lineHeight = 15.sp,
            modifier = Modifier.padding(start = 15.dp, end = 15.dp, bottom = 16.dp),
        )
    }
}

@androidx.compose.runtime.Composable
private fun ApiRow(e: ApiEntry, onCopy: () -> Unit) {
    val colors = Filet.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 15.dp, end = 15.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, colors.lineSoft, RoundedCornerShape(10.dp))
            .background(colors.raised)
            .clickable(onClick = onCopy)
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(e.call, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, color = colors.accent, modifier = Modifier.weight(1f))
            if (e.needs.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Text(
                    e.needs,
                    fontSize = 9.5.sp,
                    color = colors.warn,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(colors.warn.copy(alpha = 0.12f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Text("→ " + e.returns, fontSize = 10.5.sp, color = colors.fg3, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.height(4.dp))
        Text(e.doc, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface, lineHeight = 16.sp)
        Spacer(Modifier.height(6.dp))
        Code(e.example)
    }
}

@androidx.compose.runtime.Composable
private fun Code(text: String) {
    val colors = Filet.colors
    Text(
        text,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        color = colors.fg2,
        lineHeight = 15.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(colors.sunken)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

private val HEADER_EXAMPLE = """
    -- @name    Sort downloads
    -- @read    local:///storage/emulated/0/Download
    -- @write   local:///storage/emulated/0/Download
    -- @pick    read
    -- @timeout 30
""".trimIndent()
