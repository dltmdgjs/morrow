package com.example.myserver.dto.chat.tool;

/** Model-facing date range. Member identity is injected by the server, never by the model. */
public record AiChatToolDateRangeRequest(String startDate, String endDate) {}
