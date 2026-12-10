package cn.localledger.app;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.DatabaseErrorHandler;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;

/** Debug-only device fixtures cannot address the normal ledger or its preferences. */
final class RefundIsolatedContext extends ContextWrapper {
  private final String prefix;
  RefundIsolatedContext(Context base,String prefix){super(base);if(!prefix.matches("qa_refund_[a-z]+_"))throw new IllegalArgumentException("Invalid fixture namespace");this.prefix=prefix;}
  @Override public Context getApplicationContext(){return this;}
  @Override public File getDatabasePath(String name){return super.getDatabasePath(prefix+name);}
  @Override public SQLiteDatabase openOrCreateDatabase(String name,int mode,SQLiteDatabase.CursorFactory factory){return super.openOrCreateDatabase(prefix+name,mode,factory);}
  @Override public SQLiteDatabase openOrCreateDatabase(String name,int mode,SQLiteDatabase.CursorFactory factory,DatabaseErrorHandler handler){return super.openOrCreateDatabase(prefix+name,mode,factory,handler);}
  @Override public boolean deleteDatabase(String name){return super.deleteDatabase(prefix+name);}
  @Override public SharedPreferences getSharedPreferences(String name,int mode){return super.getSharedPreferences(prefix+name,mode);}
  @Override public Object getSystemService(String name){if(name.equals(Context.NOTIFICATION_SERVICE)||name.equals(Context.JOB_SCHEDULER_SERVICE)||name.equals(Context.APPWIDGET_SERVICE))return null;return super.getSystemService(name);}
  void clearDatabases(){for(String name:super.databaseList())if(name.startsWith(prefix))super.deleteDatabase(name);}
}
