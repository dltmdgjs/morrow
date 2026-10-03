package com.example.myserver.service.chatguard;

/** What an allowed user wants to do, independently of the topic safety boundary. */
public enum ChatIntent {
    CASUAL_COACHING, PERSONAL_RECORD_QUERY, PERSONAL_COACHING, RECORD_ACTION, APP_HELP,
    KNOWLEDGE_QUESTION, PERSONAL_KNOWLEDGE_COMPARISON, GREETING, GENERAL_HEALTH_CHAT, UNKNOWN
}
