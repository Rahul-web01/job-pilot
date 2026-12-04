package com.jobpilot.autopilot;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;

/** Lets tests in other packages check Autopilot's fit rule. */
public final class AutopilotFitAccess {

    private AutopilotFitAccess() {
    }

    public static boolean fits(String location, int score, Profile p) {
        Job j = new Job();
        j.setLocation(location);
        j.setScore(score);
        return AutopilotService.fits(j, p);
    }
}
