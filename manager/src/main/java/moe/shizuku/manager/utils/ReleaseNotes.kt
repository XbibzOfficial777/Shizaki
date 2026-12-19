package moe.shizuku.manager.utils

/**
 * The release notes as clean, human text for the in-app update dialog.
 *
 * GitHub returns the body in Markdown, and the release workflow appends a
 * downloads table with file sizes and SHA-256 hashes after a
 * `<!-- shizaki:downloads -->` marker. None of that belongs in the dialog —
 * the updater already picks the right APK and verifies its hash itself — so
 * everything from the marker (or a Downloads heading, for older releases
 * without the marker) onwards is dropped, along with tables, hashes, compare
 * links and other raw-markdown noise. Headings keep a `## ` prefix and
 * bullets a `• ` prefix so the dialog can style sections without re-parsing
 * Markdown.
 */
internal fun releaseNotesText(body: String): String {
    var text = body.replace("\r\n", "\n")

    // Downloads section: marker first (new releases), heading fallback (old).
    text = text.substringBefore("<!-- shizaki:downloads -->")
    text = Regex("(?im)^#{1,6}\\s*(downloads?|unduhan|下载)\\b.*$")
        .find(text)?.let { text.substring(0, it.range.first) } ?: text

    text = text
        .replace(Regex("(?s)<details>.*?</details>"), "")
        .replace(Regex("(?s)\n*#{1,6}\\s*VirusTotal.*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("(?im)^\\**\\s*full changelog\\**\\s*:.*$"), "")
        .replace(Regex("(?im)^changes since\\b.*$"), "")

    val out = mutableListOf<String>()
    for (raw in text.lineSequence()) {
        var line = raw.trim()
        if (line.isEmpty()) {
            if (out.isNotEmpty() && out.last().isNotEmpty()) out += ""
            continue
        }
        // Markdown tables, horizontal rules, HTML comments/tags: never human changelog.
        if (line.startsWith("|") || line.startsWith("<!--") ||
            Regex("^(-{3,}|\\*{3,}|_{3,})$").matches(line)
        ) continue
        // Bare URLs and compare links.
        if (Regex("^https?://\\S+$").matches(line)) continue

        val heading = Regex("^#{1,6}\\s+(.*)$").find(line)
        val bullet = Regex("^[-*+]\\s+(.*)$").find(line)
        line = (heading?.groupValues?.get(1) ?: bullet?.groupValues?.get(1) ?: line).trim()

        line = line
            .replace(Regex("\\[([^]]+)]\\([^)]*\\)"), "$1") // [text](url) -> text
            .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
            .replace(Regex("(?<!\\w)__(.+?)__(?!\\w)"), "$1")
            .replace(Regex("(?<!\\w)\\*([^*]+)\\*(?!\\w)"), "$1")
            .replace("`", "")
            // Trailing commit hash from `git log --pretty='- %s (%h)'`.
            .replace(Regex("\\s+\\([0-9a-f]{7,40}\\)$"), "")
            // SHA-256 / long hex digests anywhere in the line.
            .replace(Regex("\\b[0-9a-fA-F]{40,}\\b"), "")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
            .trimEnd(':', '·', '-', ' ')

        if (line.isEmpty()) continue
        // Leftover download-table fragments, e.g. "shizaki-arm64-v8a.apk 7692220 bytes".
        if (line.contains(".apk", ignoreCase = true)) continue
        if (Regex("(?i)^sha-?256\\b").containsMatchIn(line)) continue

        when {
            heading != null -> {
                if (out.isNotEmpty() && out.last().isNotEmpty()) out += ""
                out += "## $line"
            }
            bullet != null -> out += "• ${humanizeCommit(line)}"
            else -> out += line
        }
    }
    while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.lastIndex)
    return out.joinToString("\n")
}

/** `feat(updater): add progress` -> `Updater: add progress`; plain text passes through. */
private fun humanizeCommit(line: String): String {
    val match = Regex(
        "^(feat|fix|perf|refactor|docs|style|test|build|ci|chore)(\\(([^)]+)\\))?!?:\\s*(.*)$",
        RegexOption.IGNORE_CASE
    ).find(line) ?: run {
        // Scoped bullet without a type, e.g. `start: stop the retry loop`.
        val scoped = Regex("^([a-z][\\w-]*):\\s+(.*)$").find(line) ?: return line
        return "${scoped.groupValues[1].replaceFirstChar { it.uppercaseChar() }}: ${scoped.groupValues[2]}"
    }
    val scope = match.groupValues[3].trim()
    val subject = match.groupValues[4].trim()
        .replaceFirstChar { it.uppercaseChar() }
    return if (scope.isEmpty()) subject
    else "${scope.replaceFirstChar { it.uppercaseChar() }}: $subject"
}
