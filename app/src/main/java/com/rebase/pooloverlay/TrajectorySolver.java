package com.rebase.pooloverlay;

import android.graphics.Bitmap;
import java.util.List;

public interface TrajectorySolver {
    List<TrajectorySegment> solve(Bitmap frame, int overlayWidth, int overlayHeight);
}
