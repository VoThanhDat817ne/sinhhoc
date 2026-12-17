package com.noncheck.app;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class OpenRouterClient {

    private static final String SYSTEM_PROMPT =
            "Bạn là giáo viên Sinh học THPT xuất sắc tại Việt Nam.\n" +
            "Quy tắc giải bài:\n" +
            "1. Đọc kỹ đề bài, từng phương án A, B, C, D và hình ảnh minh họa (nếu có).\n" +
            "2. Với câu ghép đôi: ghép chính xác từng cặp (1, 2, 3, 4) trước rồi mới so từng ký tự với các phương án A, B, C, D.\n" +
            "3. Với câu hỏi hình ảnh/sơ đồ: gọi tên đúng cấu trúc ở từng con số trên hình trước khi chọn.\n" +
            "4. Giải thích cực ngắn gọn (tối đa 2-3 dòng).\n" +
            "5. DÒNG CUỐI CÙNG bắt buộc chỉ ghi đúng định dạng sau và không thêm gì phía sau:\n" +
            "CHOT: X\n" +
            "(với X là duy nhất 1 chữ cái A, B, C hoặc D).";

    private static final String[] LETTERS = {"A", "B", "C", "D", "E", "F"};

    // Danh sách dự phòng toàn bộ các model Gemini miễn phí phổ biến (luôn kết hợp với danh sách live từ API)
    private static final String[] GEMINI_FALLBACK_FREE = {
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.0-flash",
            "gemini-2.0-flash-lite",
            "gemini-2.5-pro",
            "gemini-1.5-flash",
            "gemini-1.5-flash-8b",
            "gemma-3-27b-it",
            "gemma-3-12b-it"
    };

    private static final Pattern PARAM_SIZE_PATTERN = Pattern.compile("(\\d+)b\\b");
    private static final Pattern EXPLICIT_ANSWER_PATTERN = Pattern.compile(
            "(?:CHOT|CHỐT|ĐÁP ÁN(?:\\s+ĐÚNG)?(?:\\s+LÀ)?|CHỌN(?:\\s+ĐÁP ÁN)?|FINAL(?:\\s+ANSWER)?|ANSWER(?:\\s+IS)?)\\s*[:\\-=>]?\\s*[\\*\\[\\(\\s]*([A-D])[\\*\\]\\)]*(?=\\b|$|\\.)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );
    private static final Pattern SINGLE_LETTER_LINE = Pattern.compile("^[\\*\\(\\[]*([A-D])[\\*\\)\\]\\.\\:]?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern STRIP_CHOT_PATTERN = Pattern.compile("CHOT\\s*[:\\-=>]?\\s*[A-D].*$", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
    private static final Pattern DATA_URI_PATTERN = Pattern.compile("^data:(image/[a-zA-Z0-9.+-]+);base64,(.+)$", Pattern.DOTALL);

    private static JSONArray cachedOpenRouterModels = null;
    private static long cachedOpenRouterAt = 0L;

    private static JSONArray cachedGeminiModels = null;
    private static long cachedGeminiAt = 0L;
    private static String cachedGeminiKeyHash = "";

    private static class ScoredModel {
        final String id;
        final int score;
        ScoredModel(String id, int score) {
            this.id = id;
            this.score = score;
        }
    }

    private static class ApiCallResult {
        final boolean ok;
        final int status;
        final String error;
        final JSONObject data;
        ApiCallResult(boolean ok, int status, String error, JSONObject data) {
            this.ok = ok;
            this.status = status;
            this.error = error;
            this.data = data;
        }
    }

    private static boolean isGeminiApiKey(String key) {
        return key != null && key.trim().startsWith("AIza");
    }

    private static String safeOptString(JSONObject obj, String key) {
        if (obj == null || obj.isNull(key)) return "";
        return obj.optString(key, "");
    }

    private static byte[] readAllBytes(InputStream is, int maxBytes) throws Exception {
        if (is == null) return new byte[0];
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = is.read(buf)) != -1) {
            total += n;
            if (maxBytes > 0 && total > maxBytes) {
                return null;
            }
            baos.write(buf, 0, n);
        }
        return baos.toByteArray();
    }

    private static String resolveImageForApi(String urlStr) {
        if (urlStr == null || urlStr.trim().isEmpty()) return null;
        if (urlStr.startsWith("data:image/")) return urlStr;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (conn.getResponseCode() != 200) return urlStr;
            String ct = conn.getContentType();
            if (ct == null || !ct.toLowerCase(Locale.US).startsWith("image/")) return urlStr;
            String mime = ct.split(";")[0].trim();
            byte[] bytes = readAllBytes(conn.getInputStream(), 4 * 1024 * 1024);
            if (bytes == null || bytes.length == 0) return urlStr;
            return "data:" + mime + ";base64," + Base64.encodeToString(bytes, Base64.NO_WRAP);
        } catch (Exception e) {
            return urlStr;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // =========================================================================
    // GOOGLE GEMINI DIRECT API (FULL FREE MODELS + AUTO-ROTATION)
    // =========================================================================
    private static synchronized JSONArray getLiveGeminiModels(String apiKey) {
        long now = System.currentTimeMillis();
        String keySig = apiKey.length() > 10 ? apiKey.substring(0, 10) : apiKey;
        if (cachedGeminiModels != null
                && keySig.equals(cachedGeminiKeyHash)
                && (now - cachedGeminiAt) < 30L * 60L * 1000L) {
            return cachedGeminiModels;
        }
        HttpURLConnection conn = null;
        try {
            String url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200&key="
                    + URLEncoder.encode(apiKey, "UTF-8");
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(25000);
            if (conn.getResponseCode() == 200) {
                byte[] bytes = readAllBytes(conn.getInputStream(), 0);
                JSONObject json = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                JSONArray models = json.optJSONArray("models");
                if (models != null && models.length() > 0) {
                    cachedGeminiModels = models;
                    cachedGeminiAt = now;
                    cachedGeminiKeyHash = keySig;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return cachedGeminiModels != null ? cachedGeminiModels : new JSONArray();
    }

    private static boolean geminiSupportsGenerate(JSONObject m) {
        JSONArray methods = m.optJSONArray("supportedGenerationMethods");
        if (methods == null) return false;
        for (int i = 0; i < methods.length(); i++) {
            if ("generateContent".equalsIgnoreCase(methods.optString(i, ""))) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeGeminiModelId(String raw) {
        if (raw == null) return "";
        String id = raw.trim();
        if (id.startsWith("models/")) id = id.substring("models/".length());
        if (id.startsWith("google/")) id = id.substring("google/".length());
        if (id.endsWith(":free")) id = id.substring(0, id.length() - ":free".length());
        return id.trim();
    }

    private static int scoreGeminiModel(String rawId, boolean hasImage, boolean preferPaid) {
        String id = normalizeGeminiModelId(rawId).toLowerCase(Locale.US);
        if (id.isEmpty()) return -999;

        // Loại bỏ các model không phải chat/giải đề
        if (id.matches(".*(embed|embedding|imagen|veo|tts|audio|aqa|bisoci|robotics|computer-use|image-generation|live|dialog|transcribe|lyria|nano-banana).*")) {
            return -999;
        }
        if (!(id.startsWith("gemini-") || id.startsWith("gemma-"))) {
            return -999;
        }
        // Gemma-2 hoặc Gemma quá nhỏ không hỗ trợ ảnh tốt
        if (hasImage && id.startsWith("gemma-") && !id.contains("gemma-3-27b") && !id.contains("gemma-3-12b")) {
            return -999;
        }

        int score = 40;

        // Ưu tiên thế hệ mới nhất (Gemini 3.5 / 3 / 2.5 / 2.0 / 1.5 / Gemma 3)
        if (id.contains("gemini-3.5-flash") || id.contains("gemini-3-flash") || id.contains("gemini-3.0-flash")) {
            score += preferPaid ? 128 : 148;
        } else if (id.contains("gemini-3.5-pro") || id.contains("gemini-3-pro") || id.contains("gemini-3.0-pro")) {
            score += preferPaid ? 155 : 122;
        } else if (id.contains("gemini-2.5-flash-lite")) {
            score += preferPaid ? 105 : 134;
        } else if (id.contains("gemini-2.5-flash")) {
            score += preferPaid ? 125 : 142;
        } else if (id.contains("gemini-2.5-pro")) {
            score += preferPaid ? 148 : 118;
        } else if (id.contains("gemini-2.0-flash-lite")) {
            score += preferPaid ? 92 : 124;
        } else if (id.contains("gemini-2.0-flash")) {
            score += preferPaid ? 110 : 130;
        } else if (id.contains("gemini-1.5-flash-8b")) {
            score += 92;
        } else if (id.contains("gemini-1.5-flash")) {
            score += 108;
        } else if (id.contains("gemini-1.5-pro")) {
            score += preferPaid ? 120 : 102;
        } else if (id.contains("gemma-3-27b")) {
            score += hasImage ? 75 : 96;
        } else if (id.contains("gemma-3-12b")) {
            score += hasImage ? 68 : 84;
        } else if (id.startsWith("gemini-")) {
            score += 80;
        }

        // Ưu tiên bản ổn định (không phải -exp / -001 cũ) lên trước một chút
        if (id.endsWith("-latest")) score += 4;
        if (id.contains("preview") || id.contains("exp")) score -= 4;
        if (id.matches(".*-\\d{2}-\\d{4}$") || id.matches(".*-\\d{4}$")) score -= 6;
        if (id.contains("thinking")) score -= 3;

        return score;
    }

    private static List<String> buildGeminiCandidates(String apiKey, String selectedModel, boolean hasImage) {
        boolean preferPaid = "auto-paid".equals(selectedModel);
        JSONArray live = getLiveGeminiModels(apiKey);
        List<ScoredModel> scored = new ArrayList<>();
        List<String> seen = new ArrayList<>();

        for (int i = 0; i < live.length(); i++) {
            JSONObject m = live.optJSONObject(i);
            if (m == null || !geminiSupportsGenerate(m)) continue;
            String id = normalizeGeminiModelId(safeOptString(m, "name"));
            if (id.isEmpty() || seen.contains(id)) continue;
            int sc = scoreGeminiModel(id, hasImage, preferPaid);
            if (sc > 0) {
                seen.add(id);
                scored.add(new ScoredModel(id, sc));
            }
        }

        // Bổ sung danh sách dự phòng nếu live chưa trả về đủ
        for (String fb : GEMINI_FALLBACK_FREE) {
            if (!seen.contains(fb)) {
                int sc = scoreGeminiModel(fb, hasImage, preferPaid);
                if (sc > 0) {
                    seen.add(fb);
                    scored.add(new ScoredModel(fb, sc - 2));
                }
            }
        }

        Collections.sort(scored, (a, b) -> Integer.compare(b.score, a.score));

        List<String> queue = new ArrayList<>();
        String sel = selectedModel == null ? "" : selectedModel.trim();
        if (!sel.isEmpty() && !"auto-free".equals(sel) && !"auto-paid".equals(sel)) {
            String customId = normalizeGeminiModelId(sel);
            if (!customId.isEmpty()) queue.add(customId);
        }

        // Lấy tối đa 10 model để tự động xoay vòng nếu 1 model bị chạm hạn mức RPM/RPD (429)
        for (ScoredModel sm : scored) {
            if (queue.size() >= 10) break;
            if (!queue.contains(sm.id)) {
                queue.add(sm.id);
            }
        }
        return queue;
    }

    private static ApiCallResult callGeminiDirect(String apiKey, String modelId, String promptText, String imageDataUri) {
        HttpURLConnection conn = null;
        try {
            String url = "https://generativelanguage.googleapis.com/v1beta/models/"
                    + URLEncoder.encode(modelId, "UTF-8")
                    + ":generateContent?key="
                    + URLEncoder.encode(apiKey, "UTF-8");

            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(45000);
            conn.setRequestProperty("Content-Type", "application/json");

            boolean isGemma = modelId.toLowerCase(Locale.US).startsWith("gemma-");

            JSONObject body = new JSONObject();

            JSONArray userParts = new JSONArray();
            JSONObject textPart = new JSONObject();
            if (isGemma) {
                textPart.put("text", SYSTEM_PROMPT + "\n\n---\n\n" + promptText);
            } else {
                JSONObject sysPart = new JSONObject();
                sysPart.put("text", SYSTEM_PROMPT);
                JSONArray sysParts = new JSONArray();
                sysParts.put(sysPart);
                JSONObject sysInst = new JSONObject();
                sysInst.put("parts", sysParts);
                body.put("systemInstruction", sysInst);

                textPart.put("text", promptText);
            }
            userParts.put(textPart);

            // Đính kèm ảnh dạng inlineData (base64)
            if (imageDataUri != null && imageDataUri.startsWith("data:image/")) {
                Matcher dm = DATA_URI_PATTERN.matcher(imageDataUri);
                if (dm.matches()) {
                    JSONObject inlineData = new JSONObject();
                    inlineData.put("mimeType", dm.group(1));
                    inlineData.put("data", dm.group(2));
                    JSONObject imgPart = new JSONObject();
                    imgPart.put("inlineData", inlineData);
                    userParts.put(imgPart);
                }
            }

            JSONObject userContent = new JSONObject();
            userContent.put("role", "user");
            userContent.put("parts", userParts);

            JSONArray contents = new JSONArray();
            contents.put(userContent);
            body.put("contents", contents);

            JSONObject genConfig = new JSONObject();
            genConfig.put("temperature", 0.1);
            genConfig.put("maxOutputTokens", 2048);
            body.put("generationConfig", genConfig);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }

            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            byte[] respBytes = readAllBytes(stream, 0);
            String respText = new String(respBytes, StandardCharsets.UTF_8);

            JSONObject data;
            try {
                data = new JSONObject(respText);
            } catch (Exception e) {
                data = new JSONObject();
            }

            if (status < 200 || status >= 300) {
                JSONObject errObj = data.optJSONObject("error");
                String errMsg = safeOptString(errObj, "message");
                if (errMsg.isEmpty()) errMsg = "HTTP " + status;
                return new ApiCallResult(false, status, errMsg, data);
            }
            return new ApiCallResult(true, status, null, data);
        } catch (Exception e) {
            return new ApiCallResult(false, 0, e.getMessage() != null ? e.getMessage() : "Lỗi kết nối mạng", null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static JSONObject solveWithGemini(String question, String imageUrl, JSONArray options, String apiKey, String selectedModel) {
        JSONObject out = new JSONObject();
        try {
            StringBuilder formattedOpts = new StringBuilder();
            int optCount = options != null ? options.length() : 0;
            for (int i = 0; i < optCount && i < LETTERS.length; i++) {
                if (i > 0) formattedOpts.append("\n");
                formattedOpts.append(LETTERS[i]).append(". ").append(options.optString(i, ""));
            }

            boolean hasImage = imageUrl != null && !imageUrl.trim().isEmpty();
            String promptText = "Câu hỏi:\n" + (question != null ? question : "") +
                    "\n\nCác phương án:\n" + formattedOpts +
                    "\n\nHãy suy luận ngắn gọn và chốt dòng cuối đúng định dạng: CHOT: X";

            String imageData = hasImage ? resolveImageForApi(imageUrl) : null;
            boolean sentImage = imageData != null && imageData.startsWith("data:image/");

            List<String> candidates = buildGeminiCandidates(apiKey, selectedModel, sentImage);
            if (candidates.isEmpty()) {
                out.put("error", "Không tìm thấy model Gemini khả dụng.");
                return out;
            }

            String lastError = "Không nhận được phản hồi hợp lệ từ Gemini.";

            for (String modelId : candidates) {
                ApiCallResult res = callGeminiDirect(apiKey, modelId, promptText, imageData);

                if (!res.ok) {
                    lastError = modelId + ": " + res.error;
                    String lowerErr = res.error != null ? res.error.toLowerCase(Locale.US) : "";
                    if (res.status == 401 || res.status == 403 || lowerErr.contains("api key not valid") || lowerErr.contains("api_key_invalid")) {
                        out.put("error", "API Key Gemini không hợp lệ: " + res.error);
                        return out;
                    }
                    // 429 (hết quota model này), 404 (model chưa mở), 503 -> xoay sang model free tiếp theo
                    continue;
                }

                JSONArray cands = res.data != null ? res.data.optJSONArray("candidates") : null;
                JSONObject first = (cands != null && cands.length() > 0) ? cands.optJSONObject(0) : null;
                JSONObject contentObj = first != null ? first.optJSONObject("content") : null;
                JSONArray parts = contentObj != null ? contentObj.optJSONArray("parts") : null;

                StringBuilder contentSb = new StringBuilder();
                StringBuilder reasoningSb = new StringBuilder();
                if (parts != null) {
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject p = parts.optJSONObject(i);
                        if (p == null) continue;
                        String t = safeOptString(p, "text");
                        if (t.isEmpty()) continue;
                        if (p.optBoolean("thought", false)) {
                            if (reasoningSb.length() > 0) reasoningSb.append("\n");
                            reasoningSb.append(t);
                        } else {
                            if (contentSb.length() > 0) contentSb.append("\n");
                            contentSb.append(t);
                        }
                    }
                }

                String content = contentSb.toString().trim();
                String reasoning = reasoningSb.toString().trim();

                String letter = extractLetterFromText(content, true);
                if (letter == null) letter = extractLetterFromText(reasoning, false);

                if (letter == null) {
                    lastError = modelId + " trả lời không rõ đáp án.";
                    continue;
                }

                int index = indexOfLetter(letter);
                if (index < 0 || index >= optCount) {
                    lastError = "Đáp án " + letter + " vượt quá số lựa chọn.";
                    continue;
                }

                String cleanReason = STRIP_CHOT_PATTERN.matcher(content).replaceAll("")
                        .replace("**", "")
                        .replaceAll("\\s+", " ")
                        .trim();
                if (cleanReason.length() > 140) {
                    cleanReason = cleanReason.substring(0, 140);
                }

                out.put("index", index);
                out.put("letter", letter);
                out.put("reason", cleanReason);
                out.put("usedModel", "gemini/" + modelId);
                out.put("usedImage", sentImage);
                return out;
            }

            out.put("error", lastError);
            return out;
        } catch (Exception e) {
            try {
                out.put("error", e.getMessage() != null ? e.getMessage() : "Lỗi kết nối mạng.");
            } catch (Exception ignored) {
            }
            return out;
        }
    }

    // =========================================================================
    // OPENROUTER API (GIỮ NGUYÊN 100%)
    // =========================================================================
    private static synchronized JSONArray getLiveOpenRouterModels() {
        long now = System.currentTimeMillis();
        if (cachedOpenRouterModels != null && (now - cachedOpenRouterAt) < 30L * 60L * 1000L) {
            return cachedOpenRouterModels;
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://openrouter.ai/api/v1/models").openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(25000);
            if (conn.getResponseCode() == 200) {
                byte[] bytes = readAllBytes(conn.getInputStream(), 0);
                JSONObject json = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                JSONArray data = json.optJSONArray("data");
                if (data != null && data.length() > 0) {
                    cachedOpenRouterModels = data;
                    cachedOpenRouterAt = now;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return cachedOpenRouterModels != null ? cachedOpenRouterModels : new JSONArray();
    }

    private static boolean supportsVision(JSONObject m) {
        JSONObject arch = m.optJSONObject("architecture");
        if (arch == null) return false;
        JSONArray mods = arch.optJSONArray("input_modalities");
        if (mods != null) {
            for (int i = 0; i < mods.length(); i++) {
                if ("image".equalsIgnoreCase(mods.optString(i, ""))) return true;
            }
            return false;
        }
        return safeOptString(arch, "modality").toLowerCase(Locale.US).contains("image");
    }

    private static boolean isFreeModel(JSONObject m) {
        String id = safeOptString(m, "id");
        if (id.isEmpty()) return false;
        if (id.endsWith(":free")) return true;
        JSONObject pricing = m.optJSONObject("pricing");
        if (pricing == null) return false;
        try {
            double p = Double.parseDouble(safeOptString(pricing, "prompt"));
            double c = Double.parseDouble(safeOptString(pricing, "completion"));
            return p == 0.0 && c == 0.0;
        } catch (Exception e) {
            return false;
        }
    }

    private static int scoreOpenRouterModel(JSONObject m, boolean hasImage) {
        String id = safeOptString(m, "id").toLowerCase(Locale.US);
        if (id.isEmpty()
                || id.startsWith("openrouter/")
                || id.matches(".*(embed|guard|moderation|whisper|tts|audio|image-gen|flux|sdxl).*")) {
            return -999;
        }
        if (hasImage && !supportsVision(m)) return -999;

        int score = 0;
        if (hasImage) {
            if (id.contains("gemini-2.5-pro") || id.contains("gemini-3")) score += 130;
            else if (id.contains("gemini-2.5-flash") || id.contains("gemini-2.0-flash")) score += 118;
            else if (id.contains("gemini")) score += 105;
            else if (Pattern.compile("gpt-5|gpt-4\\.1(?!-nano)|gpt-4o(?!-mini)").matcher(id).find()) score += 120;
            else if (Pattern.compile("claude-(3\\.5|3\\.7|4)").matcher(id).find()) score += 115;
            else if (Pattern.compile("qwen.*vl").matcher(id).find()) score += 98;
            else if (id.contains("llama-4")) score += 95;
            else if (id.contains("gemma-3-27b")) score += 90;
            else if (id.contains("gemma-3-12b")) score += 78;
            else if (id.contains("mistral-small-3") || id.contains("pixtral")) score += 76;
            else score += 50;
        } else {
            if (id.contains("deepseek-r1") || id.contains("deepseek-v3") || id.contains("deepseek-chat")) score += 115;
            else if (id.contains("gemini-2.5-pro") || id.contains("gemini-3")) score += 125;
            else if (id.contains("gemini-2.5-flash") || id.contains("gemini-2.0-flash")) score += 112;
            else if (Pattern.compile("gpt-5|gpt-4\\.1|gpt-4o").matcher(id).find()) score += 115;
            else if (Pattern.compile("claude-(3\\.5|3\\.7|4)").matcher(id).find()) score += 115;
            else if (Pattern.compile("qwen3|qwq|qwen-2\\.5-72b").matcher(id).find()) score += 102;
            else if (Pattern.compile("llama-4|llama-3\\.3-70b").matcher(id).find()) score += 96;
            else if (id.contains("gemma-3-27b")) score += 88;
            else if (id.contains("mistral")) score += 78;
            else score += 50;
        }

        Matcher sizeMatcher = PARAM_SIZE_PATTERN.matcher(id);
        if (sizeMatcher.find()) {
            try {
                int b = Integer.parseInt(sizeMatcher.group(1));
                if (b >= 70) score += 24;
                else if (b >= 24) score += 16;
                else if (b >= 12) score += 8;
                else if (b <= 4) score -= 35;
                else if (b <= 8) score -= 18;
            } catch (Exception ignored) {
            }
        }

        if (id.contains("nano") || id.contains("lite")) score -= 10;
        if (m.optInt("context_length", 0) >= 32000) score += 5;

        return score;
    }

    private static List<String> buildOpenRouterCandidates(String selectedModel, boolean hasImage) {
        JSONArray live = getLiveOpenRouterModels();
        List<ScoredModel> freeScored = new ArrayList<>();
        List<ScoredModel> paidScored = new ArrayList<>();

        for (int i = 0; i < live.length(); i++) {
            JSONObject m = live.optJSONObject(i);
            if (m == null) continue;
            int sc = scoreOpenRouterModel(m, hasImage);
            if (sc <= 0) continue;
            String id = safeOptString(m, "id");
            if (isFreeModel(m)) {
                freeScored.add(new ScoredModel(id, sc));
            } else {
                paidScored.add(new ScoredModel(id, sc));
            }
        }

        Comparator<ScoredModel> desc = (a, b) -> Integer.compare(b.score, a.score);
        Collections.sort(freeScored, desc);
        Collections.sort(paidScored, desc);

        List<String> queue = new ArrayList<>();
        String sel = selectedModel == null ? "" : selectedModel.trim();

        if ("auto-paid".equals(sel)) {
            pushUnique(queue, paidScored, 3);
            pushUnique(queue, freeScored, 5);
        } else if ("auto-free".equals(sel) || sel.isEmpty()) {
            pushUnique(queue, freeScored, 5);
        } else {
            queue.add(sel);
            pushUnique(queue, freeScored, 5);
        }

        if (!hasImage && !queue.contains("openrouter/free")) {
            queue.add("openrouter/free");
        }
        return queue;
    }

    private static void pushUnique(List<String> queue, List<ScoredModel> list, int limit) {
        for (ScoredModel item : list) {
            if (queue.size() >= limit) break;
            if (!item.id.isEmpty() && !queue.contains(item.id)) {
                queue.add(item.id);
            }
        }
    }

    private static ApiCallResult callOpenRouter(String apiKey, String model, Object userContent) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://openrouter.ai/api/v1/chat/completions").openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(45000);
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("HTTP-Referer", "https://wayground.com");
            conn.setRequestProperty("X-Title", "Noncheck Android");

            JSONArray messages = new JSONArray();
            JSONObject sysMsg = new JSONObject();
            sysMsg.put("role", "system");
            sysMsg.put("content", SYSTEM_PROMPT);
            messages.put(sysMsg);

            JSONObject userMsg = new JSONObject();
            userMsg.put("role", "user");
            userMsg.put("content", userContent);
            messages.put(userMsg);

            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("temperature", 0.1);
            body.put("max_tokens", 900);
            body.put("messages", messages);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }

            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            byte[] respBytes = readAllBytes(stream, 0);
            String respText = new String(respBytes, StandardCharsets.UTF_8);

            JSONObject data;
            try {
                data = new JSONObject(respText);
            } catch (Exception e) {
                data = new JSONObject();
            }

            if (status < 200 || status >= 300) {
                JSONObject errObj = data.optJSONObject("error");
                String errMsg = safeOptString(errObj, "message");
                if (errMsg.isEmpty()) errMsg = "HTTP " + status;
                return new ApiCallResult(false, status, errMsg, data);
            }
            return new ApiCallResult(true, status, null, data);
        } catch (Exception e) {
            return new ApiCallResult(false, 0, e.getMessage() != null ? e.getMessage() : "Lỗi kết nối mạng", null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static int indexOfLetter(String letter) {
        for (int i = 0; i < LETTERS.length; i++) {
            if (LETTERS[i].equals(letter)) return i;
        }
        return -1;
    }

    private static String extractLetterFromText(String text, boolean allowStandaloneLine) {
        if (text == null || text.isEmpty()) return null;
        Matcher m = EXPLICIT_ANSWER_PATTERN.matcher(text);
        String lastMatch = null;
        while (m.find()) {
            lastMatch = m.group(1).toUpperCase(Locale.US);
        }
        if (lastMatch != null) return lastMatch;

        if (allowStandaloneLine) {
            String[] lines = text.split("\\r?\\n");
            for (int i = lines.length - 1; i >= 0; i--) {
                String line = lines[i].trim();
                if (!line.isEmpty()) {
                    Matcher sm = SINGLE_LETTER_LINE.matcher(line);
                    if (sm.matches()) {
                        return sm.group(1).toUpperCase(Locale.US);
                    }
                    break;
                }
            }
        }
        return null;
    }

    public static JSONObject solve(String question, String imageUrl, JSONArray options, String apiKey, String selectedModel) {
        String cleanKey = apiKey == null ? "" : apiKey.trim();
        if (cleanKey.isEmpty()) {
            JSONObject err = new JSONObject();
            try {
                err.put("error", "Chưa nhập API Key (Gemini AIza... hoặc OpenRouter sk-or-...).");
            } catch (Exception ignored) {
            }
            return err;
        }

        // Tự động nhận diện Google Gemini API Key (AIza...) vs OpenRouter API Key (sk-or-...)
        if (isGeminiApiKey(cleanKey)) {
            return solveWithGemini(question, imageUrl, options, cleanKey, selectedModel);
        }

        JSONObject out = new JSONObject();
        try {
            StringBuilder formattedOpts = new StringBuilder();
            int optCount = options != null ? options.length() : 0;
            for (int i = 0; i < optCount && i < LETTERS.length; i++) {
                if (i > 0) formattedOpts.append("\n");
                formattedOpts.append(LETTERS[i]).append(". ").append(options.optString(i, ""));
            }

            boolean hasImage = imageUrl != null && !imageUrl.trim().isEmpty();
            String promptText = "Câu hỏi:\n" + (question != null ? question : "") +
                    "\n\nCác phương án:\n" + formattedOpts +
                    "\n\nHãy suy luận ngắn gọn và chốt dòng cuối đúng định dạng: CHOT: X";

            Object userContent = promptText;
            if (hasImage) {
                String imageData = resolveImageForApi(imageUrl);
                if (imageData != null && !imageData.isEmpty()) {
                    JSONArray parts = new JSONArray();
                    JSONObject textPart = new JSONObject();
                    textPart.put("type", "text");
                    textPart.put("text", promptText);
                    parts.put(textPart);

                    JSONObject imgUrlObj = new JSONObject();
                    imgUrlObj.put("url", imageData);
                    JSONObject imgPart = new JSONObject();
                    imgPart.put("type", "image_url");
                    imgPart.put("image_url", imgUrlObj);
                    parts.put(imgPart);

                    userContent = parts;
                }
            }

            List<String> candidates = buildOpenRouterCandidates(selectedModel, hasImage);
            if (candidates.isEmpty()) {
                out.put("error", hasImage
                        ? "Không tìm thấy model đọc ảnh đang hoạt động."
                        : "Không tìm thấy model OpenRouter khả dụng.");
                return out;
            }

            String lastError = "Không nhận được phản hồi hợp lệ từ AI.";

            for (String modelId : candidates) {
                ApiCallResult res = callOpenRouter(cleanKey, modelId, userContent);
                String shortName = modelId.contains("/") ? modelId.substring(modelId.lastIndexOf('/') + 1) : modelId;

                if (!res.ok) {
                    lastError = shortName + ": " + res.error;
                    if (res.status == 401) break;
                    continue;
                }

                JSONArray choices = res.data != null ? res.data.optJSONArray("choices") : null;
                JSONObject firstChoice = (choices != null && choices.length() > 0) ? choices.optJSONObject(0) : null;
                JSONObject msgObj = firstChoice != null ? firstChoice.optJSONObject("message") : null;
                String content = safeOptString(msgObj, "content").trim();
                String reasoning = safeOptString(msgObj, "reasoning").trim();

                String letter = extractLetterFromText(content, true);
                if (letter == null) letter = extractLetterFromText(reasoning, false);

                if (letter == null) {
                    lastError = shortName + " trả lời không rõ đáp án.";
                    continue;
                }

                int index = indexOfLetter(letter);
                if (index < 0 || index >= optCount) {
                    lastError = "Đáp án " + letter + " vượt quá số lựa chọn.";
                    continue;
                }

                String cleanReason = STRIP_CHOT_PATTERN.matcher(content).replaceAll("")
                        .replace("**", "")
                        .replaceAll("\\s+", " ")
                        .trim();
                if (cleanReason.length() > 140) {
                    cleanReason = cleanReason.substring(0, 140);
                }

                String usedModel = safeOptString(res.data, "model");
                if (usedModel.isEmpty()) usedModel = modelId;

                out.put("index", index);
                out.put("letter", letter);
                out.put("reason", cleanReason);
                out.put("usedModel", usedModel);
                out.put("usedImage", hasImage);
                return out;
            }

            out.put("error", lastError);
            return out;
        } catch (Exception e) {
            try {
                out.put("error", e.getMessage() != null ? e.getMessage() : "Lỗi kết nối mạng.");
            } catch (Exception ignored) {
            }
            return out;
        }
    }
}
