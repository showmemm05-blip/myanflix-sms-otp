package com.myanflix.smsgateway;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.time.Instant;

final class SmsResults extends SQLiteOpenHelper {
    static final class Report {
        final String id, status, error, time;
        final boolean delivery;

        Report(Cursor row) {
            id = row.getString(0);
            status = row.getString(1);
            error = row.getString(2);
            time = row.getString(3);
            delivery = row.getInt(4) == 1;
        }
    }

    SmsResults(Context context) {
        super(context, "sms-results.db", null, 1);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("""
            CREATE TABLE attempts (
                id TEXT PRIMARY KEY, server TEXT NOT NULL, created INTEGER NOT NULL,
                send_status TEXT, send_error TEXT, send_time TEXT, send_ack INTEGER NOT NULL DEFAULT 0,
                delivery_status TEXT, delivery_time TEXT, delivery_ack INTEGER NOT NULL DEFAULT 0
            )
            """);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Unsupported results database version");
    }

    boolean begin(String id, String server) {
        ContentValues values = new ContentValues();
        values.put("id", id);
        values.put("server", server);
        values.put("created", System.currentTimeMillis());
        return getWritableDatabase().insertWithOnConflict(
                "attempts", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1;
    }

    void sent(String id, String error) {
        ContentValues values = new ContentValues();
        values.put("send_status", error == null ? "SENT" : "FAILED");
        values.put("send_error", error);
        values.put("send_time", Instant.now().toString());
        getWritableDatabase().update("attempts", values, "id=? AND send_status IS NULL", new String[]{id});
    }

    void delivered(String id, boolean delivered) {
        ContentValues values = new ContentValues();
        values.put("delivery_status", delivered ? "DELIVERED" : "DELIVERY_FAILED");
        values.put("delivery_time", Instant.now().toString());
        getWritableDatabase().update("attempts", values, "id=? AND delivery_status IS NULL", new String[]{id});
    }

    Report next(String server) {
        try (Cursor rows = getReadableDatabase().rawQuery("""
            SELECT id, send_status, send_error, send_time, 0 AS delivery, created
            FROM attempts WHERE server=? AND send_status IS NOT NULL AND send_ack=0
            UNION ALL
            SELECT id, delivery_status, NULL, delivery_time, 1 AS delivery, created
            FROM attempts WHERE server=? AND send_status='SENT' AND send_ack=1
                AND delivery_status IS NOT NULL AND delivery_ack=0
            ORDER BY delivery, created LIMIT 1
            """, new String[]{server, server})) {
            return rows.moveToFirst() ? new Report(rows) : null;
        }
    }

    void acknowledge(Report report) {
        ContentValues values = new ContentValues();
        values.put(report.delivery ? "delivery_ack" : "send_ack", 1);
        getWritableDatabase().update("attempts", values, "id=?", new String[]{report.id});
    }

    int pending(String server) {
        try (Cursor rows = getReadableDatabase().rawQuery("""
            SELECT count(*) FROM attempts WHERE server=? AND (
                (send_status IS NOT NULL AND send_ack=0)
                OR (send_status='SENT' AND send_ack=1 AND delivery_status IS NOT NULL AND delivery_ack=0)
            )
            """, new String[]{server})) {
            return rows.moveToFirst() ? rows.getInt(0) : 0;
        }
    }

    void prune() {
        String cutoff = Long.toString(System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000);
        getWritableDatabase().delete("attempts", "created < ?", new String[]{cutoff});
    }
}
