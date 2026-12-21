package cn.analyst.store;

import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ResourceMapper {
  @Select("SELECT payload FROM app_resource WHERE id=#{id} AND kind=#{kind}")
  String read(@Param("kind") String kind, @Param("id") String id);

  @Select(
    "SELECT MAX(CASE WHEN archived THEN 1 ELSE 0 END) FROM app_resource WHERE id=#{id}"
  )
  Integer archived(String id);

  @Select(
    "SELECT payload FROM app_resource WHERE kind=#{kind} AND archived=FALSE ORDER BY updated_at DESC,id"
  )
  List<String> list(String kind);

  @Insert(
    "INSERT INTO app_resource(id,kind,payload,updated_at) VALUES(#{id},#{kind},#{payload},#{now})"
  )
  void insert(
    @Param("id") String id,
    @Param("kind") String kind,
    @Param("payload") String payload,
    @Param("now") String now
  );

  @Update(
    "UPDATE app_resource SET payload=#{payload},updated_at=#{now} WHERE id=#{id} AND kind=#{kind}"
  )
  int update(
    @Param("id") String id,
    @Param("kind") String kind,
    @Param("payload") String payload,
    @Param("now") String now
  );

  @Update("UPDATE app_resource SET archived=TRUE WHERE id=#{id}")
  void archive(String id);

  @Select(
    "SELECT digest,resource_id AS resourceId,state,response_json AS responseJson FROM request_key WHERE scope=#{scope} AND request_key=#{key}"
  )
  Map<String, Object> key(
    @Param("scope") String scope,
    @Param("key") String key
  );

  @Insert(
    "INSERT INTO request_key(scope,request_key,digest,resource_id,state) VALUES(#{scope},#{key},#{digest},#{id},'RESERVED')"
  )
  void reserve(
    @Param("scope") String scope,
    @Param("key") String key,
    @Param("digest") String digest,
    @Param("id") String id
  );

  @Update(
    "UPDATE request_key SET response_json=#{response},state=#{state} WHERE scope=#{scope} AND request_key=#{key}"
  )
  void keyResult(
    @Param("scope") String scope,
    @Param("key") String key,
    @Param("response") String response,
    @Param("state") String state
  );

  @Select(
    "SELECT COALESCE(MAX(event_id),0) FROM analysis_event WHERE analysis_id=#{id}"
  )
  long lastEvent(String id);

  @Select(
    "SELECT payload FROM analysis_event WHERE analysis_id=#{id} AND event_id>#{cursor} ORDER BY event_id"
  )
  List<String> events(@Param("id") String id, @Param("cursor") long cursor);

  @Insert(
    "INSERT INTO analysis_event(analysis_id,event_id,payload) VALUES(#{id},#{seq},#{payload})"
  )
  void event(
    @Param("id") String id,
    @Param("seq") long seq,
    @Param("payload") String payload
  );

  @Select("SELECT 1")
  int ping();

  @Update(
    "UPDATE request_key SET state='UNKNOWN' WHERE scope=#{scope} AND state='RESERVED'"
  )
  void unknownScope(String scope);
}
