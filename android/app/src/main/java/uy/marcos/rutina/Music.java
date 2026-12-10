package uy.marcos.rutina;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.List;

/** Música integrada: muestra lo que suena en otra app (YT Music, Spotify…) y la controla, como hace Waze. */
class Music {
    interface Sink { void send(String json); }

    private final Context c;
    private final Sink sink;
    private final ComponentName comp;
    private final Handler h = new Handler(Looper.getMainLooper());
    private MediaSessionManager msm;
    private MediaController ctl;
    private boolean on = false;
    private String artKey = "", artData = "";

    Music(Context c, Sink sink) {
        this.c = c.getApplicationContext();
        this.sink = sink;
        this.comp = new ComponentName(this.c, MusicListener.class);
    }

    /** ¿El usuario habilitó el acceso a notificaciones para la app? (lo pide Android para ver la música de otras apps) */
    boolean granted() {
        try {
            String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
            return s != null && s.contains(c.getPackageName());
        } catch (Exception e) { return false; }
    }

    /** Abre la pantalla de Android para habilitar el acceso. */
    void grant(Context act) {
        Intent i;
        if (Build.VERSION.SDK_INT >= 30) {
            i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, comp.flattenToString());
        } else {
            i = new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
        }
        try { act.startActivity(i); }
        catch (Exception e) { try { act.startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")); } catch (Exception x) { /* nada */ } }
    }

    private final MediaSessionManager.OnActiveSessionsChangedListener changed = list -> h.post(() -> pick(list));

    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState s) { push(); }
        @Override public void onMetadataChanged(MediaMetadata m) { push(); }
        @Override public void onSessionDestroyed() { h.post(() -> pick(null)); }
    };

    void start() {
        if (on) { push(); return; }
        if (!granted()) { sink.send("{\"perm\":false}"); return; }
        try {
            msm = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            msm.addOnActiveSessionsChangedListener(changed, comp, h);
            on = true;
            pick(null);
        } catch (Exception e) { sink.send("{\"perm\":false}"); }
    }

    void stop() {
        if (!on) return;
        on = false;
        try { msm.removeOnActiveSessionsChangedListener(changed); } catch (Exception e) { /* nada */ }
        setCtl(null);
    }

    /** Elige el reproductor: el que está sonando, si no el más reciente. Nunca el contador de la propia app. */
    private void pick(List<MediaController> list) {
        if (!on) return;
        try { if (list == null) list = msm.getActiveSessions(comp); } catch (Exception e) { list = null; }
        MediaController best = null;
        if (list != null) {
            for (MediaController m : list) {
                if (c.getPackageName().equals(m.getPackageName())) continue;
                PlaybackState s = m.getPlaybackState();
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) { best = m; break; }
                if (best == null) best = m;
            }
        }
        if (best != null && ctl != null && best.getSessionToken().equals(ctl.getSessionToken())) { push(); return; }
        setCtl(best);
    }

    private void setCtl(MediaController m) {
        if (ctl != null) try { ctl.unregisterCallback(cb); } catch (Exception e) { /* nada */ }
        ctl = m;
        if (ctl != null) ctl.registerCallback(cb, h);
        push();
    }

    private void push() {
        h.removeCallbacks(doPush);
        h.postDelayed(doPush, 120); // junta varios cambios seguidos en un solo aviso a la página
    }

    private final Runnable doPush = this::sendNow;

    private void sendNow() {
        if (!on) return;
        try {
            JSONObject o = new JSONObject().put("perm", true);
            if (ctl != null) {
                String pkg = ctl.getPackageName();
                o.put("pkg", pkg).put("app", label(pkg));
                MediaMetadata md = ctl.getMetadata();
                String title = "", artist = "";
                if (md != null) {
                    title = str(md, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                    artist = str(md, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                    String k = pkg + "|" + title + "|" + artist;
                    if (!k.equals(artKey)) { artKey = k; artData = art(md); }
                } else { artKey = ""; artData = ""; }
                PlaybackState s = ctl.getPlaybackState();
                long acts = s == null ? 0 : s.getActions();
                o.put("title", title).put("artist", artist).put("art", artData)
                        .put("playing", s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING))
                        .put("next", (acts & PlaybackState.ACTION_SKIP_TO_NEXT) != 0 || s == null)
                        .put("prev", (acts & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0 || s == null);
            }
            sink.send(o.toString());
        } catch (Exception e) { /* nada */ }
    }

    void cmd(String what) {
        h.post(() -> {
            if (ctl == null) return;
            try {
                MediaController.TransportControls t = ctl.getTransportControls();
                PlaybackState s = ctl.getPlaybackState();
                boolean playing = s != null && s.getState() == PlaybackState.STATE_PLAYING;
                switch (what) {
                    case "toggle": if (playing) t.pause(); else t.play(); break;
                    case "next": t.skipToNext(); break;
                    case "prev": t.skipToPrevious(); break;
                }
            } catch (Exception e) { /* nada */ }
        });
    }

    /** Abre la app de música (la que está sonando o la que se pida). */
    void open(Context act, String pkg) {
        if (pkg == null || pkg.isEmpty()) pkg = ctl != null ? ctl.getPackageName() : "com.google.android.apps.youtube.music";
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=" + pkg));
            act.startActivity(i);
        } catch (Exception e) { /* nada */ }
    }

    private String label(String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) { return pkg; }
    }

    private static String str(MediaMetadata md, String... keys) {
        for (String k : keys) { CharSequence v = md.getText(k); if (v != null && v.length() > 0) return v.toString(); }
        return "";
    }

    /** Tapa del disco achicada, como data: URL para la página. */
    private static String art(MediaMetadata md) {
        try {
            Bitmap b = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
            if (b == null) return "";
            int s = 160, w = b.getWidth(), hh = b.getHeight(), side = Math.min(w, hh);
            Bitmap sq = Bitmap.createBitmap(b, (w - side) / 2, (hh - side) / 2, side, side);
            Bitmap sm = Bitmap.createScaledBitmap(sq, s, s, true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            sm.compress(Bitmap.CompressFormat.JPEG, 82, out);
            return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) { return ""; }
    }
}
