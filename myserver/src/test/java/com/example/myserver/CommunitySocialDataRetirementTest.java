package com.example.myserver;

import static org.assertj.core.api.Assertions.*;
import java.nio.file.Path;
import java.nio.file.Files;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** No Spring, application settings, actual credentials, network, or production database. */
class CommunitySocialDataRetirementTest {
    private static final List<String> PROTECTED=List.of("members","food_records","exercise_records","weight_records","community_profiles","community_workout_plans","community_imports");
    @Test void noStatementReferencesTheSameMysqlTemporaryTableTwice()throws Exception{
        String script=Files.readString(Path.of("community/retire-social-data.mysql.sql")).lines()
                .filter(line->!line.stripLeading().startsWith("--")).collect(java.util.stream.Collectors.joining("\n"));
        var table=java.util.regex.Pattern.compile("\\bretired_community_group_post_ids\\b",java.util.regex.Pattern.CASE_INSENSITIVE);
        for(String statement:script.split(";"))assertThat(table.matcher(statement).results().count())
                .as("MySQL cannot reopen a connection-local temporary table within one statement").isLessThanOrEqualTo(1);
    }
    @Test void removesOnlyRetiredFeaturesAndLinkedContentWhileKeepingOriginalsAndPlans()throws Exception{
        try(Connection db=fixture()){
            var protectedRows=protectedRows(db);var generalPost=rows(db,"SELECT * FROM community_posts WHERE id=2");
            db.setAutoCommit(false);cleanup(db);
            assertThat(protectedRows(db)).isEqualTo(protectedRows);
            assertThat(rows(db,"SELECT * FROM community_posts")).isEqualTo(generalPost);
            assertThat(rows(db,"SELECT id FROM community_comments")).containsExactly(List.of("21"));
            assertThat(rows(db,"SELECT post_id FROM community_images")).containsExactly(List.of("2"));
            assertThat(rows(db,"SELECT post_id FROM community_reports")).containsExactly(List.of("2"));
            assertThat(rows(db,"SELECT post_id FROM community_post_identities")).containsExactly(List.of("2"));
            assertThat(rows(db,"SELECT comment_id FROM community_comment_identities")).containsExactly(List.of("21"));
            assertThat(rows(db,"SELECT id FROM community_anonymous_aliases")).containsExactly(List.of("2"));
            assertThat(rows(db,"SELECT relation_kind,target_id FROM community_relations ORDER BY id"))
                    .containsExactly(List.of("FOLLOW","1"),List.of("BLOCK","1"),List.of("CHEER","2"),List.of("SAVE","2"),List.of("HIDE_POST","2"),List.of("HIDE_ANON","2"));
            for(String table:List.of("community_groups","community_group_posts","community_group_memberships","community_challenge_participations","community_topic_preferences"))assertThat(rows(db,"SELECT COUNT(*) FROM "+table)).containsExactly(List.of("0"));
            db.commit();var after=allRows(db);db.setAutoCommit(false);cleanup(db);db.commit();
            assertThat(allRows(db)).as("Reapplying the same snapshot cannot remove unrelated content").isEqualTo(after);
        }
    }
    @Test void callerCanRollBackEveryDeletionWithoutLosingOriginalOrCommunityData()throws Exception{
        try(Connection db=fixture()){
            var before=allRows(db);db.setAutoCommit(false);cleanup(db);db.rollback();
            assertThat(allRows(db)).isEqualTo(before);
        }
    }
    @Test void anUnpreparedSessionFailsBeforeAnyDeletion()throws Exception{
        try(Connection db=fixture()){
            try(Statement sql=db.createStatement()){sql.execute("DROP TABLE retired_community_group_post_ids");}
            var before=allRows(db);db.setAutoCommit(false);
            assertThatThrownBy(()->cleanup(db)).isInstanceOf(RuntimeException.class);db.rollback();
            assertThat(allRows(db)).isEqualTo(before);
        }
    }
    private static void cleanup(Connection db){ScriptUtils.executeSqlScript(db,new FileSystemResource(Path.of("community/retire-social-data.mysql.sql")));}
    private static Connection fixture()throws Exception{
        Connection db=DriverManager.getConnection("jdbc:h2:mem:retire-community-"+UUID.randomUUID()+";MODE=MySQL");
        try(Statement sql=db.createStatement()){
            for(String table:PROTECTED)sql.execute("CREATE TABLE "+table+"(id BIGINT PRIMARY KEY,unchanged VARCHAR(100))");
            for(String table:PROTECTED)sql.execute("INSERT INTO "+table+" VALUES(1,'보존할 원본 / 개인 계획 / 영수증')");
            sql.execute("CREATE TABLE community_groups(id BIGINT PRIMARY KEY)");
            sql.execute("CREATE TABLE community_group_memberships(id BIGINT PRIMARY KEY,group_id BIGINT REFERENCES community_groups(id))");
            sql.execute("CREATE TABLE community_challenge_participations(id BIGINT PRIMARY KEY)");
            sql.execute("CREATE TABLE community_topic_preferences(id BIGINT PRIMARY KEY)");
            sql.execute("CREATE TABLE community_posts(id BIGINT PRIMARY KEY,post_text VARCHAR(100))");
            sql.execute("CREATE TABLE community_group_posts(id BIGINT PRIMARY KEY,group_id BIGINT REFERENCES community_groups(id),post_id BIGINT UNIQUE REFERENCES community_posts(id))");
            sql.execute("CREATE TABLE community_comments(id BIGINT PRIMARY KEY,post_id BIGINT REFERENCES community_posts(id))");
            sql.execute("CREATE TABLE community_images(id BIGINT PRIMARY KEY,post_id BIGINT REFERENCES community_posts(id),image_data VARBINARY(8))");
            sql.execute("CREATE TABLE community_reports(id BIGINT PRIMARY KEY,post_id BIGINT REFERENCES community_posts(id),comment_id BIGINT REFERENCES community_comments(id))");
            sql.execute("CREATE TABLE community_post_identities(id BIGINT PRIMARY KEY,post_id BIGINT REFERENCES community_posts(id))");
            sql.execute("CREATE TABLE community_comment_identities(id BIGINT PRIMARY KEY,comment_id BIGINT REFERENCES community_comments(id))");
            sql.execute("CREATE TABLE community_anonymous_aliases(id BIGINT PRIMARY KEY,post_id BIGINT REFERENCES community_posts(id))");
            sql.execute("CREATE TABLE community_relations(id BIGINT PRIMARY KEY,relation_kind VARCHAR(12),target_id BIGINT)");
            sql.execute("INSERT INTO community_groups VALUES(1)");sql.execute("INSERT INTO community_group_memberships VALUES(1,1)");
            sql.execute("INSERT INTO community_challenge_participations VALUES(1)");sql.execute("INSERT INTO community_topic_preferences VALUES(1)");
            sql.execute("INSERT INTO community_posts VALUES(1,'삭제할 모임 글'),(2,'보존할 일반 글')");sql.execute("INSERT INTO community_group_posts VALUES(1,1,1)");
            sql.execute("INSERT INTO community_comments VALUES(11,1),(21,2)");sql.execute("INSERT INTO community_images VALUES(1,1,X'0102'),(2,2,X'0304')");
            sql.execute("INSERT INTO community_reports VALUES(1,1,11),(2,2,21)");sql.execute("INSERT INTO community_post_identities VALUES(1,1),(2,2)");
            sql.execute("INSERT INTO community_comment_identities VALUES(1,11),(2,21)");sql.execute("INSERT INTO community_anonymous_aliases VALUES(1,1),(2,2)");
            sql.execute("INSERT INTO community_relations VALUES(1,'FOLLOW',1),(2,'BLOCK',1),(3,'CHEER',1),(4,'SAVE',1),(5,'HIDE_POST',1),(6,'HIDE_ANON',1),(7,'CHEER',2),(8,'SAVE',2),(9,'HIDE_POST',2),(10,'HIDE_ANON',2)");
            sql.execute("CREATE TEMPORARY TABLE retired_community_group_post_ids(post_id BIGINT PRIMARY KEY)");sql.execute("INSERT INTO retired_community_group_post_ids SELECT DISTINCT post_id FROM community_group_posts");
        }
        return db;
    }
    private static Map<String,List<List<String>>> protectedRows(Connection db)throws SQLException{Map<String,List<List<String>>> result=new LinkedHashMap<>();for(String table:PROTECTED)result.put(table,rows(db,"SELECT * FROM "+table+" ORDER BY id"));return result;}
    private static Map<String,List<List<String>>> allRows(Connection db)throws SQLException{
        var result=protectedRows(db);for(String table:List.of("community_groups","community_group_memberships","community_group_posts","community_challenge_participations","community_topic_preferences","community_posts","community_comments","community_images","community_reports","community_post_identities","community_comment_identities","community_anonymous_aliases","community_relations"))result.put(table,rows(db,"SELECT * FROM "+table+" ORDER BY id"));return result;
    }
    private static List<List<String>> rows(Connection db,String query)throws SQLException{
        List<List<String>> result=new ArrayList<>();try(Statement sql=db.createStatement();ResultSet rows=sql.executeQuery(query)){while(rows.next()){List<String> row=new ArrayList<>();for(int i=1;i<=rows.getMetaData().getColumnCount();i++){if(rows.getMetaData().getColumnType(i)==Types.VARBINARY)row.add(HexFormat.of().formatHex(rows.getBytes(i)));else row.add(rows.getString(i));}result.add(row);}}return result;
    }
}
