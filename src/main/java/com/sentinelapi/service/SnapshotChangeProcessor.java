package com.sentinelapi.service;

import com.sentinelapi.model.Snapshot;
import com.sentinelapi.model.Source;

public interface SnapshotChangeProcessor {

    void onContentChanged(Source source, Snapshot previousSnapshot, Snapshot currentSnapshot);
}
