package com.urujlabs.linkwand;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.HashMap;

/**
 * Posts notifications the way messengers and other apps do, and takes answers. Plain Java, because
 * it runs without the app and its libraries.
 */
public class Poster extends BroadcastReceiver {
    private static final HashMap<Integer, ArrayList<Notification.MessagingStyle.Message>> talks =
            new HashMap<>();
    private NotificationManager nm;
    private Context c;

    @Override
    public void onReceive(Context x, Intent i) {
        c = x;
        nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(
                new NotificationChannel("loud", "Messages", NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(
                new NotificationChannel(
                        "soft", "Quiet things", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(
                new NotificationChannel(
                        "min", "Hardly anything", NotificationManager.IMPORTANCE_MIN));
        int id = i.getIntExtra("id", 1);
        String text = i.getStringExtra("text"),
                who = i.getStringExtra("who"),
                what = String.valueOf(i.getStringExtra("do"));
        switch (what) {
            case "chat":
                say(
                        id,
                        text,
                        new Person.Builder()
                                .setName(who == null ? "Somebody" : who)
                                .setIcon(Icon.createWithBitmap(dot(Color.MAGENTA, 160)))
                                .build());
                chat(id, i.getStringExtra("group"), false);
                break;
            case "answer":
                {
                    Bundle b = RemoteInput.getResultsFromIntent(i);
                    say(id, String.valueOf(b == null ? null : b.getCharSequence("words")), null);
                    chat(id, i.getStringExtra("group"), true);
                    break;
                }
            case "read":
            case "cancel":
                talks.remove(id);
                nm.cancel(id);
                break;
            case "plain":
                nm.notify(id, base("loud", who, text).build());
                break;
            case "soft":
                nm.notify(id, base("soft", who, text).build());
                break;
            case "min":
                nm.notify(id, base("min", who, text).build());
                break;
            case "ongoing":
                nm.notify(id, base("loud", who, text).setOngoing(true).build());
                break;
            case "progress":
                nm.notify(
                        id,
                        base("loud", who, text)
                                .setProgress(100, i.getIntExtra("at", 10), false)
                                .build());
                break;
            case "local":
                nm.notify(id, base("loud", who, text).setLocalOnly(true).build());
                break;
            case "picture":
                nm.notify(
                        id,
                        base("loud", who, text)
                                .setStyle(
                                        new Notification.BigPictureStyle()
                                                .bigPicture(dot(Color.GREEN, 1400)))
                                .build());
                break;
            case "group":
                for (int k = 0; k < 3; k++)
                    nm.notify(id + k, base("loud", who, text + " " + k).setGroup("g").build());
                nm.notify(
                        id + 9,
                        base("loud", "The group's own line", "3 new")
                                .setGroup("g")
                                .setGroupSummary(true)
                                .build());
                break;
            case "many":
                for (int k = 0; k < i.getIntExtra("count", 30); k++)
                    nm.notify(id + k % 20, base("loud", who, text + " " + k).build());
                break;
            // An app that names a file as the picture in a message, one it can't open itself.
            case "sly":
                {
                    Notification.MessagingStyle s =
                            new Notification.MessagingStyle(
                                    new Person.Builder().setName("Me").build());
                    s.addMessage(
                            new Notification.MessagingStyle.Message(
                                            text,
                                            System.currentTimeMillis(),
                                            new Person.Builder().setName("Sly").build())
                                    .setData("image/png", Uri.parse(i.getStringExtra("uri"))));
                    nm.notify(id, base("loud", who, text).setStyle(s).build());
                    break;
                }
            case "nothing":
                nm.cancelAll();
                talks.clear();
                break;
        }
    }

    private Bitmap dot(int colour, int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawColor(colour);
        return b;
    }

    private Notification.Builder base(String channel, String who, String text) {
        return new Notification.Builder(c, channel)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(who == null ? "Somebody" : who)
                .setContentText(text);
    }

    private void say(int id, String text, Person who) {
        talks.computeIfAbsent(id, k -> new ArrayList<>())
                .add(
                        new Notification.MessagingStyle.Message(
                                text, System.currentTimeMillis(), who));
    }

    private PendingIntent to(String what, int id, String group, boolean open) {
        return PendingIntent.getBroadcast(
                c,
                what.hashCode() + id,
                new Intent(c, Poster.class)
                        .putExtra("do", what)
                        .putExtra("id", id)
                        .putExtra("group", group),
                PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT < 31
                                ? 0
                                : open
                                        ? PendingIntent.FLAG_MUTABLE
                                        : PendingIntent.FLAG_IMMUTABLE));
    }

    private void chat(int id, String group, boolean quiet) {
        Notification.MessagingStyle s =
                new Notification.MessagingStyle(new Person.Builder().setName("Me").build());
        if (group != null) s.setConversationTitle(group).setGroupConversation(true);
        for (Notification.MessagingStyle.Message m : talks.get(id)) s.addMessage(m);
        nm.notify(
                id,
                base("loud", null, null)
                        .setStyle(s)
                        .setOnlyAlertOnce(quiet)
                        .setCategory(Notification.CATEGORY_MESSAGE)
                        .addAction(
                                new Notification.Action.Builder(
                                                null, "Reply", to("answer", id, group, true))
                                        .addRemoteInput(
                                                new RemoteInput.Builder("words")
                                                        .setLabel("Message")
                                                        .setChoices(
                                                                new CharSequence[] {
                                                                    "Yes", "On my way"
                                                                })
                                                        .build())
                                        .setSemanticAction(
                                                Notification.Action.SEMANTIC_ACTION_REPLY)
                                        .build())
                        .addAction(
                                new Notification.Action.Builder(
                                                null, "Mark as read", to("read", id, group, false))
                                        .setSemanticAction(
                                                Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
                                        .build())
                        .build());
    }
}
