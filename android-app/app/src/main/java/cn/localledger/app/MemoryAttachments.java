package cn.localledger.app;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.webkit.MimeTypeMap;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import java.io.*;
import java.util.Locale;
import java.util.zip.*;
public final class MemoryAttachments {
 public static void importZip(Activity a,Uri source,Runnable done){
  if(a==null||a.isFinishing()||a.isDestroyed())return;
  new Thread(()->{
   File temp=null;
   File filesDir=a.getFilesDir();
   File target=new File(filesDir,"memory-attachments.zip");
   try{
    if(!filesDir.exists()&&!filesDir.mkdirs())throw new IOException("无法创建存储目录");
    temp=File.createTempFile("memory-attachments-",".new",filesDir);
    try(InputStream in=a.getContentResolver().openInputStream(source);OutputStream out=new FileOutputStream(temp)){
     if(in==null)throw new IOException("无法打开文件");
     byte[] b=new byte[32768];
     long total=0;
     int n;
     while((n=in.read(b))!=-1){
      total+=n;
      if(total>256L*1024*1024)throw new IOException("附件包超过 256 MB");
      out.write(b,0,n);
     }
    }
    try(ZipFile zip=new ZipFile(temp)){if(!zip.entries().hasMoreElements())throw new IOException("附件包为空");}
    if(target.exists())throw new IOException("已有附件包，请先导出并保留原包");
    if(!temp.renameTo(target))throw new IOException("保存失败");
    temp=null;
    a.runOnUiThread(()->{
     if(a.isFinishing()||a.isDestroyed())return;
     Toast.makeText(a,"附件包已导入",Toast.LENGTH_LONG).show();
     if(done!=null)done.run();
    });
   }catch(Exception e){
    if(temp!=null)temp.delete();
    a.runOnUiThread(()->{
     if(a.isFinishing()||a.isDestroyed())return;
     Toast.makeText(a,"附件导入失败："+e.getMessage(),Toast.LENGTH_LONG).show();
    });
   }
  }).start();
 }
 static String zipPath(String value){
  if(value==null)return null;
  String v=Uri.decode(value).replace('\\','/');
  if(v.contains(".."))return null;
  for(String p:new String[]{"DataCenter/","Attachment/","MemoryCache/"}){
   int i=v.indexOf("/"+p);
   if(i>=0)return v.substring(i+1);
   if(v.startsWith(p))return v;
  }
  return null;
 }
 public static void open(Activity a,String value){
  if(a==null||a.isFinishing()||a.isDestroyed())return;
  String path=zipPath(value);
  if(path==null){Toast.makeText(a,"无法定位附件",Toast.LENGTH_SHORT).show();return;}
  File zip=new File(a.getFilesDir(),"memory-attachments.zip");
  if(!zip.exists()){Toast.makeText(a,"请先在数据管理中导入原始附件包",Toast.LENGTH_LONG).show();return;}
  try(ZipFile z=new ZipFile(zip)){
   ZipEntry e=z.getEntry(path);
   if(e==null||e.isDirectory())throw new IOException("附件包中未找到此文件");
   if(e.getSize()>40L*1024*1024)throw new IOException("文件过大");
   String ext=MimeTypeMap.getFileExtensionFromUrl(path);
   if(ext==null||!ext.matches("[A-Za-z0-9]{1,8}"))ext="bin";
   File dir=new File(a.getCacheDir(),"attachment_preview");
   if(!dir.exists()&&!dir.mkdirs())throw new IOException("无法创建预览目录");
   File out=File.createTempFile("memory-","."+ext,dir);
   try(InputStream in=z.getInputStream(e);OutputStream o=new FileOutputStream(out)){
    byte[] b=new byte[32768];
    long total=0;
    int n;
    while((n=in.read(b))!=-1){
     total+=n;
     if(total>40L*1024*1024)throw new IOException("文件过大");
     o.write(b,0,n);
    }
   }
   Uri u=FileProvider.getUriForFile(a,a.getPackageName()+".files",out);
   String mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.ROOT));
   Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(u,mime==null?"application/octet-stream":mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
   a.startActivity(Intent.createChooser(i,"打开附件"));
  }catch(Exception e){Toast.makeText(a,"打开失败："+e.getMessage(),Toast.LENGTH_LONG).show();}
 }
}
