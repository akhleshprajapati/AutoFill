package com.autofill.app

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.IOException
import java.util.concurrent.TimeUnit

data class SubmitResult(
    val success: Boolean,
    val message: String,
    val mappedPreview: List<String> = emptyList(),
    val retryable: Boolean = false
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
        return try {
            val getReq = Request.Builder()
                .url(rawUrl)
                .header("User-Agent", UA)
                .get()
                .build()

            val html: String
            val finalUrl: String

            client.newCall(getReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val canRetry = resp.code >= 500 || resp.code == 429 || resp.code == 408
                    return SubmitResult(
                        false,
                        "Failed to open form (HTTP ${resp.code})",
                        retryable = canRetry
                    )
                }
                finalUrl = resp.request.url.toString()
                html = resp.body?.string()
                    ?: return SubmitResult(false, "Empty form response", retryable = true)
            }

            if (finalUrl.contains("accounts.google.com", ignoreCase = true)) {
                return SubmitResult(false, "Form requires Google Sign-In", retryable = false)
            }

            if (html.contains("no longer accepting responses", ignoreCase = true) ||
                html.contains("closedform", ignoreCase = true)
            ) {
                return SubmitResult(false, "Form is already closed", retryable = false)
            }

            val jsonStr = extractLoadDataJson(html)
                ?: return SubmitResult(false, "Could not parse Google Form structure", retryable = false)

            val root = JSONArray(jsonStr)
            val questions = root.optJSONArray(1)?.optJSONArray(1)
                ?: return SubmitResult(false, "No questions found in form", retryable = false)

            val postUrl = extractActionUrl(html) ?: buildPostUrl(finalUrl)
            val fbzx = extractFbzx(html)

            val formBody = FormBody.Builder()
            val preview = mutableListOf<String>()
            val unmappedRequired = mutableListOf<String>()

            for (i in 0 until questions.length()) {
                val q = questions.optJSONArray(i) ?: continue
                val title = q.optString(1, "").trim()
                val qType = q.optInt(3, -1)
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

                when {
                    lower.contains("full name") || (lower.contains("name") && !lower.contains("college")) -> {
                        if (profile.fullName.isBlank()) {
                            unmappedRequired.add("$title (Profile Full Name is empty)")
                        } else {
                            formBody.add(key, profile.fullName)
                            preview.add("$title ->${profile.fullName}")
                        }
                    }

                    lower.contains("college") || lower.contains("university") || lower.contains("institution") -> {
                        if (profile.collegeName.isBlank()) {
                            unmappedRequired.add("$title (Profile College Name is empty)")
                        } else {
                            formBody.add(key, profile.collegeName)
                            preview.add("$title ->${profile.collegeName}")
                        }
                    }

                    SAT_REGEX.containsMatchIn(lower) -> {
                        val matched = matchOption(profile.satAvailability, options)
                        formBody.add(key, matched)
                        preview.add("$title ->$matched")
                    }

                    SUN_REGEX.containsMatchIn(lower) -> {
                        val matched = matchOption(profile.sunAvailability, options)
                        formBody.add(key, matched)
                        preview.add("$title ->$matched")
                    }

                    lower.contains("background") || lower.contains("stream") -> {
                        val matched = matchOption(profile.background, options)
                        formBody.add(key, matched)
                        preview.add("$title ->$matched")
                    }

                    lower.contains("year") || lower.contains("studying") -> {
                        if (profile.studyingYear.isBlank()) {
                            unmappedRequired.add("$title (Profile Year is empty)")
                        } else {
                            formBody.add(key, profile.studyingYear)
                            preview.add("$title ->${profile.studyingYear}")
                        }
                    }

                    lower.contains("room") || lower.contains("explanation") || lower.contains("visitor") -> {
                        val selectedLabels = mutableListOf<String>()
                        for (room in profile.rooms) {
                            val exact = options.firstOrNull { it.equals(room, ignoreCase = true) } ?: room
                            formBody.add(key, exact)
                            selectedLabels.add(exact)
                        }
                        if (profile.otherRoom.isNotBlank() && hasOtherOption) {
                            formBody.add(key, "__other_option__")
                            formBody.add("$key.other_option_response", profile.otherRoom)
                            selectedLabels.add("Other: ${profile.otherRoom}")
                        }
                        if (selectedLabels.isEmpty() && isRequired) {
                            if (hasOtherOption) {
                                formBody.add(key, "__other_option__")
                                formBody.add("$key.other_option_response", "None yet")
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
                            formBody.add(key, profile.contactNumber)
                            preview.add("$title ->${profile.contactNumber}")
                        }
                    }

                    lower.contains("comment") || lower.contains("remark") || lower.contains("note") -> {
                        if (profile.comments.isNotBlank()) {
                            formBody.add(key, profile.comments)
                            preview.add("$title ->${profile.comments}")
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

            if (unmappedRequired.isNotEmpty()) {
                return SubmitResult(
                    success = false,
                    message = "Missing required fields: ${unmappedRequired.joinToString("; ")}",
                    mappedPreview = preview,
                    retryable = false
                )
            }

            if (dryRun) {
                return SubmitResult(
                    success = true,
                    message = "Dry run OK! Ready to POST to:\n$postUrl",
                    mappedPreview = preview,
                    retryable = false
                )
            }

            formBody.add("fvv", "1")
            formBody.add("pageHistory", "0")
            if (fbzx != null) {
                formBody.add("fbzx", fbzx)
            }

            val postReq = Request.Builder()
                .url(postUrl)
                .header("User-Agent", UA)
                .header("Referer", finalUrl)
                .post(formBody.build())
                .build()

            client.newCall(postReq).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                val confirmed = resp.isSuccessful && (
                    body.contains("Your response has been recorded", ignoreCase = true) ||
                        body.contains("response has been recorded", ignoreCase = true) ||
                        body.contains("freebirdFormviewerViewResponseConfirmationMessage", ignoreCase = true) ||
                        body.contains("Submit another response", ignoreCase = true)
                    ) && !body.contains("This is a required question", ignoreCase = true)

                if (confirmed) {
                    SubmitResult(true, "Submitted successfully!", preview, retryable = false)
                } else {
                    val canRetry = resp.code >= 500 || resp.code == 429 || resp.code == 408
                    SubmitResult(
                        false,
                        "POST returned HTTP ${resp.code} without confirmation text",
                        preview,
                        retryable = canRetry
                    )
                }
            }
        } catch (e: IOException) {
            SubmitResult(
                false,
                "Network error: ${e.message ?: e.javaClass.simpleName}",
                retryable = true
            )
        } catch (e: Exception) {
            SubmitResult(
                false,
                "Error: ${e.message ?: e.javaClass.simpleName}",
                retryable = false
            )
        }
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
