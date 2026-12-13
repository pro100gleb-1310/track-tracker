package ua.putevoy.uchet;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Periodic background check for new trips (see {@link TripNotify}). Declared only in the "Автопарк" app. */
public class TripJob extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            try { TripNotify.check(getApplicationContext()); } catch (Exception ignored) { }
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) { return true; }
}
