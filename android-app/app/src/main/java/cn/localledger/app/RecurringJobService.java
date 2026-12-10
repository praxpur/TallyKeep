package cn.localledger.app;
import android.app.job.JobParameters;import android.app.job.JobService;
public final class RecurringJobService extends JobService {
 private long generation;
 @Override public boolean onStartJob(JobParameters params){long current=++generation;RecurringRunner.runJob(this,()->{if(generation==current)jobFinished(params,false);});return true;}
 @Override public boolean onStopJob(JobParameters params){generation++;return true;}
}
