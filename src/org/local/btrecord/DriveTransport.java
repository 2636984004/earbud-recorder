package org.local.btrecord;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** Drive v3 transport. One supplied account token; no credential persistence or logging. */
final class DriveTransport {
    private static final String ORIGIN = "https://www.googleapis.com";
    private static final String FILES = "/drive/v3/files";
    private static final String UPLOAD = "/upload/drive/v3/files";
    private static final String FOLDER_MIME = "application/vnd.google-apps.folder";
    private static final String MARKER = "earbudRecordingBackup";
    private static final String V = "1";
    private static final String FOLDER_FIELDS = "id,mimeType,ownedByMe,shared,trashed,appProperties";
    private static final String CLIP_FIELDS = "id,name,mimeType,size,md5Checksum,parents,ownedByMe,shared,trashed";
    private static final int MAX_RESPONSE = 256 * 1024;

    static final class ApiError extends IOException {
        public final int code;
        public final String reason;
        ApiError(int code, String reason) {
            super("Google Drive: " + code + " (" + reason + ")");
            this.code = code;
            this.reason = reason;
        }
        boolean needsAuthorization() {
            return code == 401 || (code == 403 && ("insufficientPermissions".equals(reason)
                    || "authError".equals(reason)));
        }
        boolean isTransient() {
            return code == 408 || code == 429 || (code >= 500 && code <= 599)
                    || (code == 403 && ("rateLimitExceeded".equals(reason)
                        || "userRateLimitExceeded".equals(reason)));
        }
    }

    private static String enc(String s) throws IOException { return URLEncoder.encode(s, "UTF-8"); }

    private static boolean isId(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{5,300}");
    }

    private static String requireId(String value) throws ApiError {
        if (!isId(value)) throw new ApiError(422, "invalidDriveId");
        return value;
    }

    private static HttpURLConnection open(String token, URL url, String method) throws IOException {
        if (token == null || token.isEmpty() || token.indexOf('\r') >= 0 || token.indexOf('\n') >= 0)
            throw new ApiError(401, "authError");
        if (!"https".equals(url.getProtocol()) || !"www.googleapis.com".equalsIgnoreCase(url.getHost())
                || url.getUserInfo() != null || (url.getPort() != -1 && url.getPort() != 443))
            throw new ApiError(502, "unexpectedDriveHost");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(false);
        c.setRequestMethod(method);
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Accept", "application/json");
        return c;
    }

    private static JSONObject parse(InputStream source) throws IOException {
        if (source == null) return new JSONObject();
        try (InputStream stream = source) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = stream.read(buf)) != -1) {
                if (out.size() + n > MAX_RESPONSE) throw new ApiError(502, "responseTooLarge");
                out.write(buf, 0, n);
            }
            if (out.size() == 0) return new JSONObject();
            try { return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8)); }
            catch (JSONException e) { throw new ApiError(502, "invalidDriveResponse"); }
        }
    }

    private static ApiError error(HttpURLConnection c, int code) {
        String reason = "requestRejected";
        try {
            JSONObject body = parse(c.getErrorStream()).optJSONObject("error");
            JSONArray errors = body == null ? null : body.optJSONArray("errors");
            for (int i = 0; errors != null && i < errors.length(); i++) {
                JSONObject err = errors.optJSONObject(i);
                String detail = err == null ? "" : err.optString("reason");
                if ("rateLimitExceeded".equals(detail) || "userRateLimitExceeded".equals(detail)
                        || "insufficientPermissions".equals(detail) || "authError".equals(detail)
                        || "storageQuotaExceeded".equals(detail) || "accessNotConfigured".equals(detail)
                        || "dailyLimitExceeded".equals(detail) || "appNotAuthorizedToFile".equals(detail)) {
                    reason = detail;
                    break;
                }
            }
        } catch (IOException ignored) {
            // Never include remote response details or request headers in an error.
        }
        return new ApiError(code, reason);
    }

    private static void sendJson(HttpURLConnection c, JSONObject json) throws IOException {
        byte[] body = json.toString().getBytes(StandardCharsets.UTF_8);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setFixedLengthStreamingMode(body.length);
        try (OutputStream out = c.getOutputStream()) { out.write(body); }
    }

    private static JSONObject call(String token, String method, String path, JSONObject body) throws IOException {
        HttpURLConnection c = open(token, new URL(ORIGIN + path), method);
        try {
            if (body != null) sendJson(c, body);
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw error(c, code);
            return parse(c.getInputStream());
        } finally { c.disconnect(); }
    }

    private static JSONObject meta(String token, String id, String fields) throws IOException {
        return call(token, "GET", FILES + "/" + requireId(id) + "?fields=" + enc(fields), null);
    }

    static String generateId(String token) throws IOException {
        JSONObject result = call(token, "GET", FILES
                + "/generateIds?count=1&space=drive&type=files", null);
        JSONArray ids = result.optJSONArray("ids");
        if (ids == null || ids.length() != 1 || !isId(ids.optString(0)))
            throw new ApiError(502, "missingGeneratedId");
        return ids.optString(0);
    }

    static String[] owner(String token) throws IOException {
        JSONObject info=call(token,"GET","/drive/v3/about?fields="+enc("user(emailAddress,permissionId)"),null);
        JSONObject user=info.optJSONObject("user");
        String email=user==null?"":user.optString("emailAddress");
        String id=user==null?"":user.optString("permissionId");
        if(email.isEmpty()||id.isEmpty())throw new ApiError(422,"ownerUnverified");
        return new String[]{id,email};
    }

    private static boolean isPrivateOwned(JSONObject item) {
        return item.optBoolean("ownedByMe", false) && !item.optBoolean("shared", true)
                && !item.optBoolean("trashed", true);
    }

    private static String verifyFolder(JSONObject folder, String expectedId) throws ApiError {
        String id = requireId(folder.optString("id"));
        JSONObject properties = folder.optJSONObject("appProperties");
        if ((expectedId != null && !expectedId.equals(id)) || !isPrivateOwned(folder)
                || !FOLDER_MIME.equals(folder.optString("mimeType")) || properties == null
                || !V.equals(properties.optString(MARKER)))
            throw new ApiError(422, "destinationNotPrivateAppFolder");
        return id;
    }

    static String ensureFolder(String token, String cachedFolderId) throws IOException {
        if (cachedFolderId != null && !cachedFolderId.isEmpty())
            return verifyFolder(meta(token, cachedFolderId, FOLDER_FIELDS), cachedFolderId);
        String query = "trashed = false and 'root' in parents and mimeType = '" + FOLDER_MIME
                + "' and appProperties has { key='" + MARKER + "' and value='" + V + "' }";
        JSONObject matches = call(token, "GET", FILES + "?q=" + enc(query) + "&spaces=drive&corpora=user"
                + "&pageSize=2&fields=" + enc("nextPageToken,incompleteSearch,files(" + FOLDER_FIELDS + ")"), null);
        JSONArray files = matches.optJSONArray("files");
        if (files == null || matches.optBoolean("incompleteSearch", false)
                || !matches.optString("nextPageToken", "").isEmpty())
            throw new ApiError(422, "ambiguousDriveFolder");
        if (files.length() > 1) throw new ApiError(422, "ambiguousDriveFolder");
        if (files.length() == 1) {
            JSONObject folder = files.optJSONObject(0);
            if (folder == null) throw new ApiError(502, "invalidDriveResponse");
            return verifyFolder(folder, null);
        }
        String id = generateId(token);
        JSONObject body = new JSONObject();
        try {
            body.put("id", id);
            body.put("name", "耳机录音备份");
            body.put("mimeType", FOLDER_MIME);
            body.put("parents", new JSONArray().put("root"));
            body.put("appProperties", new JSONObject().put(MARKER, V));
        } catch (JSONException e) { throw new IOException("Could not build Drive folder metadata"); }
        try { call(token, "POST", FILES + "?fields=id", body); }
        catch (ApiError e) { if (e.code != 409) throw e; }
        return verifyFolder(meta(token, id, FOLDER_FIELDS), id);
    }

    private static boolean exists(String token, String id) throws IOException {
        try { meta(token, id, "id"); return true; }
        catch (ApiError e) { if (e.code == 404) return false; throw e; }
    }

    private static URL startUpload(String token, String id, String folderId, String name,
                                   String mime, long size) throws IOException {
        JSONObject body = new JSONObject();
        try {
            body.put("name", name);
            body.put("mimeType", mime);
            body.put("id", id);
            body.put("parents", new JSONArray().put(folderId));
        } catch (JSONException e) { throw new IOException("Could not build Drive clip metadata"); }
        HttpURLConnection c = open(token, new URL(ORIGIN + UPLOAD + "?uploadType=resumable&fields=id"), "POST");
        try {
            c.setRequestProperty("X-Upload-Content-Type", mime);
            c.setRequestProperty("X-Upload-Content-Length", Long.toString(size));
            sendJson(c, body);
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw error(c, code);
            String location = c.getHeaderField("Location");
            if (location == null) throw new ApiError(502, "missingUploadUrl");
            URL target;
            try { target = new URL(location); }
            catch (IOException e) { throw new ApiError(502, "invalidUploadUrl"); }
            if (!UPLOAD.equals(target.getPath())) throw new ApiError(502, "unexpectedUploadPath");
            return target;
        } finally { c.disconnect(); }
    }

    static void upload(String token, String folderId, String id, String name, String mime,
                       InputStream input, long size) throws IOException {
        requireId(id);
        requireId(folderId);
        if (input == null || size <= 0 || name == null || name.isEmpty() || name.contains("/")
                || !("audio/flac".equals(mime) || "audio/mp4".equals(mime)))
            throw new ApiError(422, "invalidLocalClip");
        verifyFolder(meta(token, folderId, FOLDER_FIELDS), folderId);

        // Idempotent recovery after a successful upload whose response was lost.
        URL upload = null;
        if (!exists(token, id)) {
            try { upload = startUpload(token, id, folderId, name, mime, size); }
            catch (ApiError e) { if (e.code != 409) throw e; }
        }
        String checksum;
        if (upload == null) {
            checksum = copyAndDigest(input, null, size);
        } else {
            HttpURLConnection c = open(token, upload, "PUT");
            try {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", mime);
                c.setFixedLengthStreamingMode(size);
                try (OutputStream out = c.getOutputStream()) { checksum = copyAndDigest(input, out, size); }
                int code = c.getResponseCode();
                if (code == 308 || code == 404) throw new ApiError(503, "incompleteUpload");
                if ((code < 200 || code >= 300) && code != 409) throw error(c, code);
            } finally { c.disconnect(); }
        }
        JSONObject result;
        try { result = meta(token, id, CLIP_FIELDS); }
        catch (ApiError e) {
            if (e.code != 404) throw e;
            throw new ApiError(503, "uploadedClipNotYetVisible");
        }
        verifyClip(result, id, folderId, name, mime, size, checksum);
    }

    private static void verifyClip(JSONObject item, String id, String folderId, String name,
                                   String mime, long size, String checksum) throws ApiError {
        JSONArray parents = item.optJSONArray("parents");
        if (!id.equals(item.optString("id")) || !name.equals(item.optString("name"))
                || !mime.equals(item.optString("mimeType")) || !isPrivateOwned(item)
                || item.optLong("size", -1) != size || parents == null || parents.length() != 1
                || !folderId.equals(parents.optString(0))
                || !checksum.equalsIgnoreCase(item.optString("md5Checksum", "")))
            throw new ApiError(422, "cloudReadbackMismatch");
    }

    static void trashRecording(String token, BackupQueue.Entry e, BackupRunner.Consent consent) throws IOException {
        if (!"queued".equals(e.deletion)) throw new ApiError(422, "unconfirmedRemoval");
        String id = requireId(e.id), folder = requireId(e.folder);
        // Use only the durable ID reserved by this app, never name search or a folder-wide action.
        JSONObject item = meta(token, id, CLIP_FIELDS);
        verifyTrashTarget(item, e, false);
        if (item.optBoolean("trashed")) return;
        verifyFolder(meta(token, folder, FOLDER_FIELDS), folder);
        if (!consent.stillAllows(e.account)) throw new ApiError(401, "authError");
        JSONObject body = new JSONObject();
        try { body.put("trashed", true); }
        catch (JSONException ex) { throw new IOException("Could not construct trash request"); }
        call(token, "PATCH", FILES + "/" + id + "?fields=id,trashed", body);
        verifyTrashTarget(meta(token, id, CLIP_FIELDS), e, true);
    }

    static void verifyTrashTarget(JSONObject item, BackupQueue.Entry e, boolean requireTrashed) throws ApiError {
        boolean trashed = item.optBoolean("trashed", false);
        JSONArray parents = item.optJSONArray("parents");
        if (!item.has("trashed") || (requireTrashed && !trashed) || !e.id.equals(item.optString("id"))
                || !item.optBoolean("ownedByMe",false) || item.optBoolean("shared",true)
                || !"audio/flac".equals(item.optString("mimeType"))
                || item.optLong("size",-1) != e.bytes || parents == null || parents.length() != 1
                || !e.folder.equals(parents.optString(0)))
            throw new ApiError(422, "cloudTrashIdentityOrReadbackMismatch");
    }

    static String copyAndDigest(InputStream in, OutputStream out, long size) throws IOException {
        final MessageDigest md;
        try { md = MessageDigest.getInstance("MD5"); }
        catch (NoSuchAlgorithmException e) { throw new IOException("File checksum unavailable"); }
        byte[] buf = new byte[64 * 1024];
        long seen = 0;
        while (seen < size) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Upload interrupted");
            int n = in.read(buf, 0, (int)Math.min(size - seen, buf.length));
            if (n < 0) throw new ApiError(422, "localClipShortRead");
            if (n == 0) throw new IOException("Input made no progress");
            seen += n;
            md.update(buf, 0, n);
            if (out != null) out.write(buf, 0, n);
        }
        if (in.read() != -1) throw new ApiError(422, "localClipGrew");
        StringBuilder outHex = new StringBuilder(32);
        for (byte b : md.digest()) outHex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return outHex.toString();
    }

    private DriveTransport() {}
}
