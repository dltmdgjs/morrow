package com.example.myserver;

import static org.assertj.core.api.Assertions.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Executes the reviewed additive script against a disposable in-memory schema only. */
class CommunityAnonymousMigrationTest {
    @Test void migrationPreservesOriginalRowsAndNumbersAllStatusesByFirstTimeAndId()throws Exception{
        try(Connection db=DriverManager.getConnection("jdbc:h2:mem:anon-migration-"+UUID.randomUUID()+";MODE=MySQL")){
            try(Statement sql=db.createStatement()){
                sql.execute("CREATE TABLE community_posts(id BIGINT PRIMARY KEY,post_text VARCHAR(100))");
                sql.execute("CREATE TABLE community_profiles(id BIGINT PRIMARY KEY,nickname VARCHAR(24))");
                sql.execute("CREATE TABLE community_comments(id BIGINT PRIMARY KEY,post_id BIGINT,author_id BIGINT,created_at TIMESTAMP(6),comment_status VARCHAR(16),comment_text VARCHAR(100))");
                sql.execute("INSERT INTO community_posts VALUES (1,'원본 글'),(2,'삭제된 원본 글')");
                sql.execute("INSERT INTO community_profiles VALUES (10,'예전 이름 A'),(20,'예전 이름 B'),(30,'예전 이름 C')");
                sql.execute("INSERT INTO community_comments VALUES "
                        +"(1,1,20,'2025-01-01 00:00:00','DELETED','삭제 첫 댓글'),"
                        +"(2,1,10,'2025-01-01 00:00:00','HIDDEN','숨김 첫 댓글'),"
                        +"(3,1,20,'2025-01-02 00:00:00','ACTIVE','같은 사람'),"
                        +"(4,1,30,'2025-01-03 00:00:00','ACTIVE','세 번째 사람'),"
                        +"(5,2,10,'2025-01-01 00:00:00','DELETED','다른 글'),"
                        +"(6,2,20,'2025-01-02 00:00:00','HIDDEN','다른 글 두 번째')");
            }
            var originals=originals(db);var script=new FileSystemResource(Path.of("community/community-anonymous-v1.sql"));
            ScriptUtils.executeSqlScript(db,script);
            assertThat(originals(db)).isEqualTo(originals);
            assertThat(rows(db,"SELECT post_id,author_id,anonymous_number FROM community_anonymous_aliases ORDER BY post_id,anonymous_number"))
                    .containsExactly(List.of("1","20","1"),List.of("1","10","2"),List.of("1","30","3"),List.of("2","10","1"),List.of("2","20","2"));
            assertThat(rows(db,"SELECT COUNT(*) FROM community_post_identities")).containsExactly(List.of("0"));
            assertThat(rows(db,"SELECT COUNT(*) FROM community_comment_identities")).containsExactly(List.of("0"));
            var beforeAliases=rows(db,"SELECT * FROM community_anonymous_aliases ORDER BY id");
            assertThatThrownBy(()->ScriptUtils.executeSqlScript(db,script)).isInstanceOf(RuntimeException.class);
            assertThat(rows(db,"SELECT * FROM community_anonymous_aliases ORDER BY id")).isEqualTo(beforeAliases);
            assertThat(originals(db)).isEqualTo(originals);
        }
    }
    private static List<List<List<String>>> originals(Connection db)throws SQLException{
        return List.of(rows(db,"SELECT * FROM community_posts ORDER BY id"),rows(db,"SELECT * FROM community_profiles ORDER BY id"),rows(db,"SELECT * FROM community_comments ORDER BY id"));
    }
    private static List<List<String>> rows(Connection db,String query)throws SQLException{
        List<List<String>> rows=new ArrayList<>();
        try(Statement sql=db.createStatement();ResultSet result=sql.executeQuery(query)){
            while(result.next()){List<String> row=new ArrayList<>();for(int i=1;i<=result.getMetaData().getColumnCount();i++)row.add(result.getString(i));rows.add(row);}
        }
        return rows;
    }
}
