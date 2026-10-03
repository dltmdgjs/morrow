package com.example.myserver.dto.chat;

import java.util.List;

public record ChatRoomsResponse(List<ChatRoomResponse> rooms, boolean hasMore, Long nextBeforeId) { }
