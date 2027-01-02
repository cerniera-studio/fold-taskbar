package com.cerniera.stage;

import android.app.*;
import android.content.*;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.*;
import android.os.*;
import android.util.Log;

/** Isola's test: real notifications and a real media session, as a phone, a map and a player would give them. */
public class Live extends BroadcastReceiver {
    static MediaSession session;

    @Override public void onReceive(Context x, Intent i) {
        Context c = x.getApplicationContext();
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("live", "Live", NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel("quiet", "Quiet", NotificationManager.IMPORTANCE_LOW));
        String did = i.getStringExtra("did");
        if (did != null) {
            Log.i("Stage", "did " + did);
            if (did.equals("answer")) nm.notify(1, call(c, false)); else nm.cancel(did.equals("exit") ? 2 : 1);
            return;
        }
        switch (String.valueOf(i.getStringExtra("live"))) {
            case "ring": nm.notify(1, call(c, true)); break;
            case "callend": nm.cancel(1); break;
            case "nav": nm.notify(2, new Notification.Builder(c, "quiet").setSmallIcon(android.R.drawable.ic_menu_directions)
                .setCategory(Notification.CATEGORY_NAVIGATION).setOngoing(true).setContentTitle(i.getStringExtra("far"))
                .setContentText("Turn right onto Wellington Street").setSubText("12 min")
                .addAction(new Notification.Action.Builder((Icon) null, "Exit navigation", did(c, "exit", 5)).build()).build()); break;
            case "navend": nm.cancel(2); break;
            case "play":
                if (session == null) {
                    session = new MediaSession(c, "stage");
                    session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Sea Glass")
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, "The Tidewrights").putLong(MediaMetadata.METADATA_KEY_DURATION, 252000).build());
                    session.setCallback(new MediaSession.Callback() {
                        @Override public void onPlay() { Log.i("Stage", "did play"); state(PlaybackState.STATE_PLAYING, at()); }
                        @Override public void onPause() { Log.i("Stage", "did pause"); state(PlaybackState.STATE_PAUSED, at()); }
                        @Override public void onSeekTo(long p) { Log.i("Stage", "did seek " + p); state(PlaybackState.STATE_PLAYING, p); }
                    }, new Handler(Looper.getMainLooper()));
                    session.setActive(true);
                }
                state(PlaybackState.STATE_PLAYING, 75000); break;
            case "silence": if (session != null) { session.release(); session = null; } break;
        }
    }

    static long at() { PlaybackState s = session.getController().getPlaybackState(); return s == null ? 0 : s.getPosition(); }
    static void state(int st, long p) {
        session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY).setState(st, p, 1f).build());
    }
    static PendingIntent did(Context c, String what, int n) {
        return PendingIntent.getBroadcast(c, n, new Intent(c, Live.class).putExtra("did", what), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
    static Notification call(Context c, boolean ringing) {
        Person who = new Person.Builder().setName("Carla").setImportant(true).build();
        return new Notification.Builder(c, "live").setSmallIcon(android.R.drawable.sym_call_incoming).setCategory(Notification.CATEGORY_CALL).setOngoing(true)
            .setStyle(ringing ? Notification.CallStyle.forIncomingCall(who, did(c, "decline", 1), did(c, "answer", 2)) : Notification.CallStyle.forOngoingCall(who, did(c, "hangup", 3)))
            .setFullScreenIntent(PendingIntent.getActivity(c, 4, new Intent(c, Stage.class), PendingIntent.FLAG_IMMUTABLE), true).build();
    }
}
