package com.playslot.administration.application.port.out;

import java.util.List;
import java.util.UUID;

import com.playslot.administration.application.port.in.ReadAdminDashboard.Entry;
import com.playslot.administration.application.port.in.ReadAdminDashboard.Section;
import com.playslot.administration.application.port.in.ReadAdminDashboard.Summary;

public interface AdminDashboardStore {
    Summary summary();

    List<Entry> entries(Section section, int offset, int limit);

    void audit(UUID actorId, Section section, Integer page);
}
