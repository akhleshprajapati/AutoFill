package com.autofill.app

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class SubmitResult(
    val success: Boolean,
    val message: String,
    val mappedPreview: List<String> = emptyList(),
    val retryable: Boolean = false,
    val fallbackUrl: String? = null
)

object FormSubmitter {

    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val SAT_REGEX = Regex("""\b(sat|saturday)\b""")
    private val SUN_REGEX = Regex("""\b(sun|sunday)\b""")

    fun submitForm(rawUrl: String, profile: FormProfile, dryRun: Boolean): SubmitResult {
        val html: String
        val finalUrl: String

        // Phase 1: GET form HTML (safe to retry on network/5xx errors)
        try {
            val getReq = Request.Builder()
                .url(rawUrl)
                .header("User-Agent", UA)
                .get()
                .build()

            client.newCall(getReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val canRetry = resp.code >= 500 || resp.code == 429 || resp.code == 408
                    return SubmitResult(
                        success = false,
                        message = "Failed to open form (HTTP ${resp.code})",
                        retryable = canRetry,
                        fallbackUrl = rawUrl
                    )
                }
                finalUrl = resp.request.url.toString()
                html = resp.body?.string()
                    ?: return SubmitResult(false, "Empty form response", retryable = true, fallbackUrl = rawUrl)
            }
        } catch (e: IOException) {
            return SubmitResult(
                success = false,
                message = "Network error loading form: ${e.message ?: e.javaClass.simpleName}",
                retryable = true,
                fallbackUrl = rawUrl
            )
        } catch (e: Exception) {
            return SubmitResult(
                success = false,
                message = "Error loading form: ${e.message ?: e.javaClass.simpleName}",
                retryable = false,
                fallbackUrl = rawUrl
            )
        }

        if (finalUrl.contains("accounts.google.com", ignoreCase = true)) {
            return SubmitResult(false, "Form requires Google Sign-In", retryable = false, fallbackUrl = rawUrl)
        }

        if (html.contains("no longer accepting responses", ignoreCase = true) ||
            html.contains("closedform", ignoreCase = true)
        ) {
            return SubmitResult(false, "Form is already closed", retryable = false, fallbackUrl = finalUrl)
        }

        val jsonStr = extractLoadDataJson(html)
            ?: return SubmitResult(false, "Could not parse Google Form structure", retryable = false, fallbackUrl = finalUrl)

        return try {
            val root = JSONArray(jsonStr)
            val questions = root.optJSONArray(1)?.optJSONArray(1)
                ?: return SubmitResult(false, "No questions found in form", retryable = false, fallbackUrl = finalUrl)

            val postUrl = extractActionUrl(html) ?: buildPostUrl(finalUrl)
            val fbzx = extractFbzx(html)

            val formBody = FormBody.Builder()
            val prefillPairs = mutableListOf<Pair<String, String>>()
            val preview = mutableListOf<String>()
            val unmappedRequired = mutableListOf<String>()
            var pageBreaks = 0

            fun addField(key: String, value: String) {
                formBody.add(key, value)
                prefillPairs.add(key to value)
            }

            for (i in 0 until questions.length()) {
                val q = questions.optJSONArray(i) ?: continue
                val title = q.optString(1, "").trim()
                val qType = q.optInt(3, -1)
                if (qType == 8) {
                    pageBreaks++
                    continue
                }
                val items = q.optJSONArray(4) ?: continue
                val firstItem = items.optJSONArray(0) ?: continue
                val entryId = firstItem.optLong(0, -1L)
                if (entryId <= 0L) continue

                val isRequired = firstItem.optInt(2, 0) == 1
                val optionsArr = firstItem.optJSONArray(1)
                val options = mutableListOf<String>()
                var hasOtherOption = false
                if (optionsArr != null) {
                    for (j in 0 until optionsArr.length()) {
                        val opt = optionsArr.optJSONArray(j) ?: continue
                        val text = opt.optString(0, "")
                        val isOtherFlag = opt.optInt(4, 0) == 1
                        if (isOtherFlag) {
                            hasOtherOption = true
                        } else if (text.isNotBlank()) {
                            options.add(text)
                        }
                    }
                }

                val key = "entry.$entryId"
                val lower = title.lowercase()

                // Check college/university/institution BEFORE name so "Institution Name" maps properly
                when {
                    lower.contains("college") || lower.contains("university") || lower.contains("institution") || lower.contains("school") -> {
                        if (profile.collegeName.isBlank()) {
                            unmappedRequired.add("$title (Profile College Name is empty)")
                        } else {
                            addField(key, profile.collegeName)
                            preview.add("$title ->${profile.collegeName}")
                        }
                    }

                    lower.contains("full name") || lower.contains("your name") || lower.contains("name") -> {
                        if (profile.fullName.isBlank()) {
                            unmappedRequired.add("$title (Profile Full Name is empty)")
                        } else {
                            addField(key, profile.fullName)
                            preview.add("$title ->${profile.fullName}")
                        }
                    }

                    SAT_REGEX.containsMatchIn(lower) -> {
                        val matched = matchOption(profile.satAvailability, options)
                        addField(key, matched)
                        preview.add("$title ->$matched")
                    }

                    SUN_REGEX.containsMatchIn(lower) -> {
                        val matched = matchOption(profile.sunAvailability, options)
                        addField(key, matched)
                        preview.add("$title ->$matched")
                    }

                    lower.contains("background") || lower.contains("stream") -> {
                        val matched = matchOption(profile.background, options)
                        addField(key, matched)
                        preview.add("$title ->$matched")
                    }

                    lower.contains("year") || lower.contains("studying") -> {
                        if (profile.studyingYear.isBlank()) {
                            unmappedRequired.add("$title (Profile Year is empty)")
                        } else {
                            addField(key, profile.studyingYear)
                            preview.add("$title ->${profile.studyingYear}")
                        }
                    }

                    lower.contains("room") || lower.contains("explanation") || lower.contains("visitor") -> {
                        val selectedLabels = mutableListOf<String>()
                        for (room in profile.rooms) {
                            val exact = options.firstOrNull { it.equals(room, ignoreCase = true) } ?: room
                            addField(key, exact)
                            selectedLabels.add(exact)
                        }
                        if (profile.otherRoom.isNotBlank() && hasOtherOption) {
                            addField(key, "__other_option__")
                            addField("$key.other_option_response", profile.otherRoom)
                            selectedLabels.add("Other: ${profile.otherRoom}")
                        }
                        if (selectedLabels.isEmpty() && isRequired) {
                            if (hasOtherOption) {
                                addField(key, "__other_option__")
                                addField("$key.other_option_response", "None yet")
                                selectedLabels.add("Other: None yet")
                            } else {
                                unmappedRequired.add("$title (Select at least 1 room or Other text)")
                            }
                        }
                        preview.add("$title ->${selectedLabels.joinToString(", ")}")
                    }

                    lower.contains("contact") || lower.contains("phone") || lower.contains("mobile") || lower.contains("number") -> {
                        if (profile.contactNumber.isBlank()) {
                            unmappedRequired.add("$title (Profile Contact Number is empty)")
                        } else {
                            addField(key, profile.contactNumber)
                            preview.add("$title ->${profile.contactNumber}")
                        }
                    }

                    lower.contains("comment") || lower.contains("remark") || lower.contains("note") -> {
                        if (profile.comments.isNotBlank()) {
                            addField(key, profile.comments)
                            preview.add("$title ->${profile.comments}")
                        } else if (isRequired) {
                            addField(key, "-")
                            preview.add("$title -> - (required fallback)")
                        } else {
                            preview.add("$title -> (skipped optional)")
                        }
                    }

                    else -> {
                        if (isRequired) {
                            unmappedRequired.add("New required field: $title (type=$qType)")
                        } else {
                            preview.add("$title -> (unmapped optional, skipped)")
                        }
                    }
                }
            }

            val prefillUrl = buildPrefillUrl(finalUrl, prefillPairs)

            if (unmappedRequired.isNotEmpty()) {
                return SubmitResult(
                    success = false,
                    message = "Missing required fields: ${unmappedRequired.joinToString("; ")}",
                    mappedPreview = preview,
                    retryable = false,
                    fallbackUrl = prefillUrl
                )
            }

            if (dryRun) {
                return SubmitResult(
                    success = true,
                    message = "Dry run OK! Ready to POST to:\n$postUrl",
                    mappedPreview = preview,
                    retryable = false,
                    fallbackUrl = prefillUrl
                )
            }

            val pageHistory = (0..pageBreaks).joinToString(",")
            formBody.add("fvv", "1")
            formBody.add("pageHistory", pageHistory)
            if (fbzx != null) {
                formBody.add("fbzx", fbzx)
            }

            // Phase 2: POST response (never auto-retry on POST IOException to prevent duplicate submits)
            val postReq = Request.Builder()
                .url(postUrl)
                .header("User-Agent", UA)
                .header("Referer", finalUrl)
                .post(formBody.build())
                .build()

            try {
                client.newCall(postReq).execute().use { resp ->
                    val body = resp.body?.string() ?: ""
                    val confirmed = resp.isSuccessful && (
                        body.contains("Your response has been recorded", ignoreCase = true) ||
                            body.contains("response has been recorded", ignoreCase = true) ||
                            body.contains("freebirdFormviewerViewResponseConfirmationMessage", ignoreCase = true) ||
                            body.contains("Submit another response", ignoreCase = true)
                        ) && !body.contains("This is a required question", ignoreCase = true)

                    if (confirmed) {
                        SubmitResult(true, "Submitted successfully!", preview, retryable = false, fallbackUrl = prefillUrl)
                    } else {
                        SubmitResult(
                            success = false,
                            message = "POST returned HTTP ${resp.code} without confirmation text",
                            mappedPreview = preview,
                            retryable = false,
                            fallbackUrl = prefillUrl
                        )
                    }
                }
            } catch (e: IOException) {
                SubmitResult(
                    success = false,
                    message = "Connection dropped during submit (${e.message ?: "timeout"}). Check or submit manually.",
                    mappedPreview = preview,
                    retryable = false,
                    fallbackUrl = prefillUrl
                )
            }
        } catch (e: Exception) {
            SubmitResult(
                success = false,
                message = "Error parsing form: ${e.message ?: e.javaClass.simpleName}",
                retryable = false,
                fallbackUrl = finalUrl
            )
        }
    }

    private fun buildPrefillUrl(finalUrl: String, pairs: List<Pair<String, String>>): String {
        val base = finalUrl.substringBefore("?").trimEnd('/')
        val viewUrl = if (base.endsWith("/viewform")) base else "$base/viewform"
        if (pairs.isEmpty()) return viewUrl
        val qs = pairs.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return "$viewUrl?usp=pp_url&$qs"
    }

    private fun matchOption(preferred: String, options: List<String>): String {
        return options.firstOrNull { it.equals(preferred, ignoreCase = true) }
            ?: options.firstOrNull { it.contains(preferred, ignoreCase = true) }
            ?: preferred
    }

    private fun extractActionUrl(html: String): String? {
        val m = Regex("""action="(https://docs\.google\.com/forms/[^"]*formResponse[^"]*)"""").find(html)
        return m?.groupValues?.getOrNull(1)?.replace("&amp;", "&")
    }

    private fun buildPostUrl(finalUrl: String): String {
        val clean = finalUrl.substringBefore("?")
        return if (clean.endsWith("/viewform")) {
            clean.removeSuffix("/viewform") + "/formResponse"
        } else {
            clean.trimEnd('/') + "/formResponse"
        }
    }

    private fun extractFbzx(html: String): String? {
        val m = Regex("""name="fbzx"\s+value="([^"]+)"""").find(html)
        return m?.groupValues?.getOrNull(1)
    }

    private fun extractLoadDataJson(html: String): String? {
        val marker = "FB_PUBLIC_LOAD_DATA_"
        val idx = html.indexOf(marker)
        if (idx == -1) return null
        val start = html.indexOf('[', idx)
        if (start == -1) return null

        var depth = 0
        var inString = false
        var escape = false

        for (i in start until html.length) {
            val c = html[i]
            if (escape) {
                escape = false
                continue
            }
            if (c == '\\' && inString) {
                escape = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '[') depth++
                else if (c == ']') {
                    depth--
                    if (depth == 0) return html.substring(start, i + 1)
                }
            }
        }
        return null
    }
}
