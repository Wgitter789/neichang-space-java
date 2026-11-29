package cn.neichang.space.contract;

import static cn.neichang.space.contract.Domain.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.*;

@Mapper
interface GearMapper {
  String EQUIPMENT_FIELDS =
      "id, name, model, category, status, total_quantity, remark, created_at, updated_at";
  String ACTIVE = "state IN ('PENDING','APPROVED','BORROWED')";
  String EQUIPMENT_FILTER =
      """
      <where>
        <if test="keyword != null">AND (LOCATE(#{keyword}, name) &gt; 0 OR LOCATE(#{keyword}, model) &gt; 0)</if>
        <if test="category != null">AND category = #{category}</if>
        <if test="status != null">AND status = #{status}</if>
      </where>
      """;
  String BORROW_SELECT =
      """
      SELECT br.id, br.equipment_id, eq.name AS equipment_name, eq.model AS equipment_model,
             br.user_id, owner.username, br.quantity, br.start_time, br.end_time, br.purpose, br.state,
             br.reviewer_id, reviewer.username AS reviewer_name, br.review_time, br.reject_reason,
             br.pickup_time, br.return_time, br.created_at, br.updated_at
      FROM contract_borrow_requests br
      JOIN contract_equipments eq ON eq.id = br.equipment_id
      JOIN contract_users owner ON owner.id = br.user_id
      LEFT JOIN contract_users reviewer ON reviewer.id = br.reviewer_id
      """;
  String BORROW_FILTER =
      """
      <where>
        <if test="equipmentId != null">AND br.equipment_id = #{equipmentId}</if>
        <if test="userId != null">AND br.user_id = #{userId}</if>
        <if test="state != null">AND br.state = #{state}</if>
      </where>
      """;

  @Select(
      "SELECT id, username, password_hash, role FROM contract_users WHERE username = #{username}")
  User user(String username);

  @Select(
      "<script>SELECT "
          + EQUIPMENT_FIELDS
          + " FROM contract_equipments "
          + EQUIPMENT_FILTER
          + " ORDER BY id LIMIT #{paging.size} OFFSET #{paging.offset}</script>")
  List<Equipment> equipments(EquipmentQuery query);

  @Select("<script>SELECT COUNT(*) FROM contract_equipments " + EQUIPMENT_FILTER + "</script>")
  long equipmentCount(EquipmentQuery query);

  @Select("SELECT " + EQUIPMENT_FIELDS + " FROM contract_equipments WHERE id = #{id} FOR UPDATE")
  Equipment lockEquipment(long id);

  @Insert(
      """
      INSERT INTO contract_equipments (name, model, category, status, total_quantity, remark, created_at, updated_at)
      VALUES (#{name}, #{model}, #{category}, #{status}, #{totalQuantity}, #{remark}, #{createdAt}, #{updatedAt})
      """)
  @Options(useGeneratedKeys = true, keyProperty = "id")
  void addEquipment(Map<String, Object> values);

  @Update(
      """
      UPDATE contract_equipments SET name=#{name}, model=#{model}, category=#{category}, status=#{status},
          total_quantity=#{totalQuantity}, remark=#{remark}, updated_at=#{updatedAt} WHERE id=#{id}
      """)
  void updateEquipment(Equipment equipment);

  @Select("SELECT COUNT(*) FROM contract_borrow_requests WHERE equipment_id=#{id} AND " + ACTIVE)
  long activeCount(long id);

  @Select(
      "<script>SELECT equipment_id, SUM(quantity) AS used FROM contract_borrow_requests WHERE "
          + ACTIVE
          + """
          AND equipment_id IN <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
          AND end_time &gt; #{start}
          <choose>
            <when test="end != null">AND start_time &lt; #{end}</when>
            <otherwise>AND start_time &lt;= #{start}</otherwise>
          </choose>
          GROUP BY equipment_id</script>
          """)
  List<Usage> occupancy(
      @Param("ids") List<Long> ids,
      @Param("start") LocalDateTime start,
      @Param("end") LocalDateTime end);

  @Insert(
      """
      INSERT INTO contract_borrow_requests (equipment_id, user_id, quantity, start_time, end_time, purpose, state, created_at, updated_at)
      VALUES (#{equipmentId}, #{userId}, #{quantity}, #{start}, #{end}, #{purpose}, 'PENDING', #{now}, #{now})
      """)
  @Options(useGeneratedKeys = true, keyProperty = "id")
  void addBorrow(Map<String, Object> values);

  @Select(BORROW_SELECT + " WHERE br.id=#{id}")
  Borrow borrow(long id);

  @Select(
      "<script>"
          + BORROW_SELECT
          + BORROW_FILTER
          + " ORDER BY br.created_at DESC, br.id DESC LIMIT #{paging.size} OFFSET"
          + " #{paging.offset}</script>")
  List<Borrow> borrows(BorrowQuery query);

  @Select("<script>SELECT COUNT(*) FROM contract_borrow_requests br " + BORROW_FILTER + "</script>")
  long borrowCount(BorrowQuery query);

  @Select("SELECT equipment_id FROM contract_borrow_requests WHERE id=#{id}")
  Long borrowEquipmentId(long id);

  @Select("SELECT id, user_id, state FROM contract_borrow_requests WHERE id=#{id} FOR UPDATE")
  BorrowLock lockBorrow(long id);

  @Update(
      """
      <script>
      UPDATE contract_borrow_requests <set>
        state=#{state}, updated_at=#{now},
        <if test="reviewer != null">reviewer_id=#{reviewer}, review_time=#{now}, reject_reason=#{reason},</if>
        <if test="state.name() == 'BORROWED'">pickup_time=#{now},</if>
        <if test="state.name() == 'RETURNED'">return_time=#{now},</if>
      </set> WHERE id=#{id}
      </script>
      """)
  void setBorrowState(
      @Param("id") long id,
      @Param("state") State state,
      @Param("now") LocalDateTime now,
      @Param("reviewer") Long reviewer,
      @Param("reason") String reason);

  @Insert(
      """
      INSERT INTO contract_idempotency_records (user_id, request_key, fingerprint) VALUES (#{user}, #{key}, #{fingerprint})
      ON DUPLICATE KEY UPDATE request_key=request_key
      """)
  void ensureIdempotency(
      @Param("user") long user, @Param("key") byte[] key, @Param("fingerprint") String fingerprint);

  @Select(
      """
      SELECT fingerprint, CAST(response_json AS CHAR CHARACTER SET utf8mb4) AS response_json, expires_at
      FROM contract_idempotency_records WHERE user_id=#{user} AND request_key=#{key} FOR UPDATE
      """)
  Idempotency lockIdempotency(@Param("user") long user, @Param("key") byte[] key);

  @Update(
      """
      UPDATE contract_idempotency_records SET fingerprint=#{fingerprint}, response_json=#{data}, expires_at=#{expires}
      WHERE user_id=#{user} AND request_key=#{key}
      """)
  void saveIdempotency(
      @Param("user") long user,
      @Param("key") byte[] key,
      @Param("fingerprint") String fingerprint,
      @Param("data") String data,
      @Param("expires") LocalDateTime expires);
}
