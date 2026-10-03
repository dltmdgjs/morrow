package com.example.myserver.dto.chat;

import jakarta.validation.constraints.Size;

public record ChatRoomRequest(@Size(max = 80) String title) { }
