package com.urujlabs.linkwand.other;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import java.util.ArrayList;

/**
 * Shares the files named in "names" with LinkWand, as any app does, and leaves. In Java, because
 * this app has no Kotlin with it.
 */
public class Shares extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ArrayList<Uri> all = new ArrayList<>();
        for (String n : getIntent().getStringExtra("names").split(","))
            all.add(Uri.parse("content://com.example.shares/" + n));
        Intent i =
                new Intent(all.size() > 1 ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND)
                        .setClassName(
                                "com.urujlabs.linkwand", "com.urujlabs.linkwand.app.SendActivity")
                        .setType("application/octet-stream")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (all.size() > 1) i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, all);
        else i.putExtra(Intent.EXTRA_STREAM, all.get(0));
        ClipData d = ClipData.newRawUri("", all.get(0));
        for (int k = 1; k < all.size(); k++) d.addItem(new ClipData.Item(all.get(k)));
        i.setClipData(d);
        startActivity(i);
        finish();
    }
}
