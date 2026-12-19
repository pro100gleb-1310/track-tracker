package ua.putevoy.uchet;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * "Автопарк": notifications about trips, with no server of our own (Firebase Spark plan).
 * Driver: the owner's app keeps the last few events in drivers/{id}.tripNews as {id, at, title, text}.
 * Owner: trips that drivers entered wait in "trips" with status "pending".
 * While this app runs, the page passes the items here as they arrive; otherwise {@link TripJob} checks every ~15 minutes
 * over Firestore REST (one document for a driver, one query for the owner), signed in with the user's own Firebase
 * refresh token, so the usual security rules apply.
 */
final class TripNotify {
    static final String CHANNEL = "trips";
    private static final int JOB_ID = 4201;
    private TripNotify() { }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("tripnotify", Context.MODE_PRIVATE); }

    /** Saves how to reach the driver's doc and starts the periodic check. */
    static void setup(Context c, String json) throws Exception {
        JSONObject o = new JSONObject(json);
        prefs(c).edit()
                .putString("apiKey", o.getString("apiKey"))
                .putString("projectId", o.getString("projectId"))
                .putString("refreshToken", o.getString("refreshToken"))
                .putString("driverId", o.optString("driverId"))
                .putString("role", o.getString("role"))
                .apply();
        channel(c);
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(JOB_ID) == null) {
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, TripJob.class))
                    .setPeriodic(15 * 60 * 1000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build());
        }
    }

    /** Driver signed out: forget everything and stop checking. */
    static void stop(Context c) {
        prefs(c).edit().clear().apply();
        c.getSystemService(JobScheduler.class).cancel(JOB_ID);
        c.getSystemService(NotificationManager.class).cancelAll();
    }

    static String openTab(Context c) { return "owner".equals(prefs(c).getString("role", "")) ? "trips" : "mytrips"; }

    /**
     * Picks the items not seen before and remembers them; posts a notification for each when show is true.
     * The first call after sign-in only remembers what is there, so old items do not pop up.
     */
    static synchronized JSONArray process(Context c, JSONArray items, boolean show) {
        SharedPreferences p = prefs(c);
        String had = p.getString("seen", null);
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        try { if (had != null) { JSONArray a = new JSONArray(had); for (int i = 0; i < a.length(); i++) seen.add(a.getString(i)); } }
        catch (Exception ignored) { }
        JSONArray fresh = new JSONArray();
        boolean changed = had == null;
        for (int i = 0; i < items.length(); i++) {
            JSONObject n = items.optJSONObject(i);
            if (n == null) continue;
            String key = n.optString("id", String.valueOf(n.optLong("at")));
            if (seen.add(key)) { changed = true; if (had != null) fresh.put(n); }
        }
        if (changed) {
            JSONArray out = new JSONArray();
            int skip = Math.max(0, seen.size() - 300), i = 0;
            for (String k : seen) if (i++ >= skip) out.put(k);
            p.edit().putString("seen", out.toString()).apply();
        }
        if (show) for (int k = fresh.length() - 1; k >= 0; k--) post(c, fresh.optJSONObject(k), openTab(c));
        return fresh;
    }

    private static void channel(Context c) {
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Новые ходки", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Ходки и поощрения, которые записал хозяин");
        c.getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    private static void post(Context c, JSONObject n, String tab) {
        channel(c);
        Intent open = new Intent(c, MainActivity.class)
                .putExtra(MainActivity.EXTRA_OPEN, tab)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String title = n.optString("title", "Новая ходка"), text = n.optString("text");
        Notification no = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(0xFFF2B81F)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setWhen(n.optLong("at", System.currentTimeMillis()))
                .setShowWhen(true)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        try {
            c.getSystemService(NotificationManager.class).notify(n.optString("id", String.valueOf(n.optLong("at"))).hashCode(), no);
        } catch (SecurityException ignored) { } // notifications are switched off for the app
    }

    /** Background check: one token refresh and one read (driver: own document, owner: pending trips). */
    static void check(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        String key = p.getString("apiKey", null), project = p.getString("projectId", null),
                refresh = p.getString("refreshToken", null), driver = p.getString("driverId", ""), role = p.getString("role", "");
        if (key == null || project == null || refresh == null) return;

        JSONObject tok = new JSONObject(http("https://securetoken.googleapis.com/v1/token?key=" + key, null, "application/x-www-form-urlencoded",
                "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(refresh, "UTF-8")));
        String idToken = tok.getString("id_token"), newRefresh = tok.optString("refresh_token", refresh);
        if (!newRefresh.equals(refresh)) p.edit().putString("refreshToken", newRefresh).apply();
        String base = "https://firestore.googleapis.com/v1/projects/" + project + "/databases/(default)/documents";
        JSONArray items = new JSONArray();

        if ("owner".equals(role)) {
            String q = "{\"structuredQuery\":{\"from\":[{\"collectionId\":\"trips\"}],\"where\":{\"fieldFilter\":{\"field\":{\"fieldPath\":\"status\"},"
                    + "\"op\":\"EQUAL\",\"value\":{\"stringValue\":\"pending\"}}},\"limit\":100}}";
            JSONArray rows = new JSONArray(http(base + ":runQuery?key=" + key, idToken, "application/json", q));
            for (int i = 0; i < rows.length(); i++) {
                JSONObject d = rows.getJSONObject(i).optJSONObject("document");
                JSONObject f = d == null ? null : d.optJSONObject("fields");
                if (f == null) continue;
                String name = d.optString("name"), date = str(f.optJSONObject("date"));
                if (date.length() == 10) date = date.substring(8) + "." + date.substring(5, 7) + "." + date.substring(0, 4);
                JSONObject n = new JSONObject();
                n.put("id", name.substring(name.lastIndexOf('/') + 1));
                n.put("at", num(f.optJSONObject("createdAt")));
                n.put("title", "Ходка от водителя");
                n.put("text", str(f.optJSONObject("driverName")) + ": " + str(f.optJSONObject("routeName")) + " · " + date
                        + " · " + str(f.optJSONObject("truckName")));
                items.put(n);
            }
        } else if (!driver.isEmpty()) {
            JSONObject docu = new JSONObject(http(base + "/drivers/" + URLEncoder.encode(driver, "UTF-8")
                    + "?mask.fieldPaths=tripNews&key=" + key, idToken, null, null));
            JSONObject fields = docu.optJSONObject("fields");
            JSONObject arr = fields == null ? null : fields.optJSONObject("tripNews");
            JSONObject av = arr == null ? null : arr.optJSONObject("arrayValue");
            JSONArray vals = av == null ? null : av.optJSONArray("values");
            if (vals != null) for (int i = 0; i < vals.length(); i++) {
                JSONObject m = vals.getJSONObject(i).optJSONObject("mapValue");
                JSONObject f = m == null ? null : m.optJSONObject("fields");
                if (f == null) continue;
                JSONObject n = new JSONObject();
                long at = num(f.optJSONObject("at"));
                String id = str(f.optJSONObject("id"));
                n.put("id", id.isEmpty() ? String.valueOf(at) : id);
                n.put("at", at);
                n.put("title", str(f.optJSONObject("title")));
                n.put("text", str(f.optJSONObject("text")));
                items.put(n);
            }
        } else return;
        process(c, items, true);
    }

    private static long num(JSONObject v) {
        if (v == null) return 0;
        if (v.has("integerValue")) return Long.parseLong(v.optString("integerValue", "0"));
        return (long) v.optDouble("doubleValue", 0);
    }

    private static String str(JSONObject v) { return v == null ? "" : v.optString("stringValue", ""); }

    private static String http(String url, String bearer, String type, String body) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(20000);
        if (bearer != null) h.setRequestProperty("Authorization", "Bearer " + bearer);
        if (body != null) {
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", type);
            try (OutputStream o = h.getOutputStream()) { o.write(body.getBytes("UTF-8")); }
        }
        int code = h.getResponseCode();
        InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        if (in != null) try (InputStream i = in) { byte[] buf = new byte[8192]; int r; while ((r = i.read(buf)) > 0) b.write(buf, 0, r); }
        h.disconnect();
        if (code >= 400) throw new Exception("HTTP " + code + ": " + b.toString("UTF-8"));
        return b.toString("UTF-8");
    }
}
