package app.zenbrowser.android.passwords

import app.zenbrowser.android.browser.SearchHandler

enum class DuplicateAction {
    SKIP,
    REPLACE,
    KEEP_EXISTING
}

class ParsedChromeCredential(
    val name: String,
    val url: String,
    val origin: String,
    val username: String,
    private val passwordChars: CharArray,
    val notes: String,
    val isDuplicate: Boolean = false,
    val existingId: Long = 0L,
    val resolution: DuplicateAction = if (isDuplicate) DuplicateAction.SKIP else DuplicateAction.REPLACE
) {
    /** Returns a copy for immediate encryption; call wipe() once import finishes or cancels. */
    fun passwordCopy(): CharArray = passwordChars.copyOf()

    fun wipe() {
        passwordChars.fill('\u0000')
    }

    fun withResolution(action: DuplicateAction): ParsedChromeCredential = ParsedChromeCredential(
        name = name,
        url = url,
        origin = origin,
        username = username,
        passwordChars = passwordChars,
        notes = notes,
        isDuplicate = isDuplicate,
        existingId = existingId,
        resolution = action
    )
}

data class ChromeImportSummary(
    val importedCount: Int,
    val replacedCount: Int,
    val skippedCount: Int
)

data class ChromeCsvParseResult(
    val items: List<ParsedChromeCredential>,
    val skippedAndroidAppCount: Int,
    val skippedOtherCount: Int
)

/**
 * RFC-4180 compliant Chrome CSV importer.
 * - Never writes plaintext credentials to disk or logs.
 * - Detects duplicates strictly by (origin, username).
 * - Wipes in-memory plaintext buffers immediately after import or cancellation.
 */
object ChromeCsvImporter {

    fun parseCsv(
        csvContent: String,
        existingOriginsAndUsers: Map<Pair<String, String>, Long> = emptyMap()
    ): Result<List<ParsedChromeCredential>> =
        parseCsvWithStats(csvContent, existingOriginsAndUsers).map { it.items }

    fun parseCsvWithStats(
        csvContent: String,
        existingOriginsAndUsers: Map<Pair<String, String>, Long> = emptyMap()
    ): Result<ChromeCsvParseResult> {
        return runCatching {
            val cleaned = csvContent.removePrefix("\uFEFF")
            val rows = parseRfc4180Rows(cleaned)
            if (rows.isEmpty()) {
                return@runCatching ChromeCsvParseResult(emptyList(), 0, 0)
            }

            val header = rows.first().map { it.trim().lowercase() }
            val nameIdx = header.indexOf("name")
            val urlIdx = header.indexOf("url")
            val userIdx = header.indexOf("username")
            val passIdx = header.indexOf("password")
            val noteIdx = header.indexOf("note").takeIf { it >= 0 } ?: header.indexOf("notes")

            if (urlIdx < 0 || userIdx < 0 || passIdx < 0) {
                throw IllegalArgumentException(
                    "Invalid Chrome CSV format. Expected headers: name, url, username, password."
                )
            }

            val parsed = mutableListOf<ParsedChromeCredential>()
            var skippedAndroid = 0
            var skippedOther = 0
            for (r in 1 until rows.size) {
                val row = rows[r]
                if (row.all { it.isBlank() }) continue
                val rawUrl = row.getOrNull(urlIdx)?.trim().orEmpty()
                val username = row.getOrNull(userIdx)?.trim().orEmpty()
                val password = row.getOrNull(passIdx).orEmpty()
                if (rawUrl.isBlank() || username.isBlank() || password.isEmpty()) {
                    skippedOther++
                    continue
                }
                if (rawUrl.startsWith("android://", ignoreCase = true)) {
                    skippedAndroid++
                    continue
                }

                val safeUrl = SearchHandler.sanitizeNavigationUrl(rawUrl)
                    ?: SearchHandler.resolveInputToUrl(rawUrl)
                        ?.takeIf { SearchHandler.isLikelyUrl(rawUrl) }
                if (safeUrl == null) {
                    skippedOther++
                    continue
                }
                val origin = SearchHandler.extractOrigin(safeUrl)
                if (origin == null) {
                    skippedOther++
                    continue
                }
                val name = row.getOrNull(nameIdx)?.trim().orEmpty()
                    .ifBlank { SearchHandler.extractDomain(safeUrl) }
                val notes = if (noteIdx >= 0) row.getOrNull(noteIdx)?.trim().orEmpty() else ""

                val existingId = existingOriginsAndUsers[origin to username] ?: 0L
                val isDuplicate = existingId > 0L

                parsed.add(
                    ParsedChromeCredential(
                        name = name,
                        url = safeUrl,
                        origin = origin,
                        username = username,
                        passwordChars = password.toCharArray(),
                        notes = notes,
                        isDuplicate = isDuplicate,
                        existingId = existingId,
                        resolution = if (isDuplicate) DuplicateAction.KEEP_EXISTING else DuplicateAction.REPLACE
                    )
                )
            }
            ChromeCsvParseResult(
                items = parsed,
                skippedAndroidAppCount = skippedAndroid,
                skippedOtherCount = skippedOther
            )
        }
    }

    suspend fun commitImport(
        items: List<ParsedChromeCredential>,
        repository: PasswordRepository,
        session: VaultSession
    ): ChromeImportSummary {
        var imported = 0
        var replaced = 0
        var skipped = 0
        try {
            for (item in items) {
                when {
                    item.isDuplicate && item.resolution == DuplicateAction.REPLACE -> {
                        repository.saveImportedCredential(
                            name = item.name,
                            url = item.url,
                            origin = item.origin,
                            username = item.username,
                            plaintextPassword = item.passwordCopy(),
                            notes = item.notes,
                            existingId = item.existingId,
                            session = session
                        )
                        replaced++
                    }
                    item.isDuplicate -> {
                        skipped++
                    }
                    else -> {
                        repository.saveImportedCredential(
                            name = item.name,
                            url = item.url,
                            origin = item.origin,
                            username = item.username,
                            plaintextPassword = item.passwordCopy(),
                            notes = item.notes,
                            session = session
                        )
                        imported++
                    }
                }
            }
        } finally {
            items.forEach { it.wipe() }
        }
        return ChromeImportSummary(importedCount = imported, replacedCount = replaced, skippedCount = skipped)
    }

    /** Proper RFC-4180 CSV state-machine parser handling quoted commas, newlines, and doubled quotes. */
    internal fun parseRfc4180Rows(input: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < input.length && input[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow.add(field.toString())
                        field.clear()
                    }
                    '\r' -> {
                        if (i + 1 < input.length && input[i + 1] == '\n') i++
                        currentRow.add(field.toString())
                        field.clear()
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.clear()
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow.toList())
        }
        return rows
    }
}
