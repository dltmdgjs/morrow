package com.example.myserver.service.mission;

import java.util.List;

public interface MissionActionSelector {
    List<String> select(MissionActionPlanningContext context);
}
