package com.example.myserver.knowledge;

/** Deliberately excludes provider response bodies and credentials from the message. */
public class KnowledgeEmbeddingUnavailableException extends RuntimeException {
    public KnowledgeEmbeddingUnavailableException() {
        super("건강 지식 검색용 임베딩을 현재 사용할 수 없습니다.");
    }

    public KnowledgeEmbeddingUnavailableException(Throwable cause) {
        super("건강 지식 검색용 임베딩을 현재 사용할 수 없습니다.", cause);
    }
}
