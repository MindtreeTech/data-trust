package com.datatrust.lineage;

import com.datatrust.common.Db;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Lineage cache ({@code lineage_node}/{@code lineage_edge}), downstream usage and dataset changes. */
@Repository
public class LineageRepository {

    public record NodeRow(String id, String name, String type, String subtitle, String datasetId) {
    }

    private final JdbcClient jdbc;

    public LineageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<NodeRow> nodeForDataset(String datasetId) {
        return jdbc.sql("SELECT TOP 1 id, name, node_type, subtitle, dataset_id FROM dt.lineage_node "
                        + "WHERE dataset_id = :id ORDER BY id")
                .param("id", datasetId)
                .query((rs, i) -> new NodeRow(rs.getString("id"), rs.getString("name"), rs.getString("node_type"),
                        rs.getString("subtitle"), rs.getString("dataset_id")))
                .optional();
    }

    public List<NodeRow> nodes(Collection<String> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT id, name, node_type, subtitle, dataset_id FROM dt.lineage_node WHERE id IN (:ids)")
                .param("ids", ids)
                .query((rs, i) -> new NodeRow(rs.getString("id"), rs.getString("name"), rs.getString("node_type"),
                        rs.getString("subtitle"), rs.getString("dataset_id")))
                .list();
    }

    /** Edges touching any of the given nodes. */
    public List<LineageDtos.Edge> edgesTouching(Collection<String> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT from_node_id, to_node_id FROM dt.lineage_edge WHERE from_node_id IN (:ids) "
                        + "OR to_node_id IN (:ids)")
                .params(Map.of("ids", ids))
                .query((rs, i) -> new LineageDtos.Edge(rs.getString("from_node_id"), rs.getString("to_node_id")))
                .list();
    }

    public boolean hasLineage(String datasetId) {
        Integer n = jdbc.sql("""
                SELECT COUNT(*) FROM dt.lineage_node n
                WHERE n.dataset_id = :id AND EXISTS (SELECT 1 FROM dt.lineage_edge e
                      WHERE e.from_node_id = n.id OR e.to_node_id = n.id)""")
                .param("id", datasetId).query(Integer.class).single();
        return n != null && n > 0;
    }

    public List<LineageDtos.ImpactItem> impact(String datasetId) {
        return jdbc.sql("SELECT asset_name, asset_type, owner_team, users_30d FROM dt.downstream_usage "
                        + "WHERE dataset_id = :id ORDER BY users_30d DESC, asset_name")
                .param("id", datasetId)
                .query((rs, i) -> new LineageDtos.ImpactItem(rs.getString("asset_name"), rs.getString("asset_type"),
                        rs.getString("owner_team"), rs.getInt("users_30d")))
                .list();
    }

    public List<LineageDtos.Change> changes(String datasetId) {
        return jdbc.sql("SELECT changed_at, summary FROM dt.dataset_change WHERE dataset_id = :id ORDER BY changed_at DESC")
                .param("id", datasetId)
                .query((rs, i) -> new LineageDtos.Change(Db.instant(rs, "changed_at"), rs.getString("summary")))
                .list();
    }

    public void addChange(String datasetId, Instant at, String summary) {
        jdbc.sql("INSERT INTO dt.dataset_change (dataset_id, changed_at, summary) VALUES (:id, :at, :summary)")
                .param("id", datasetId).param("at", Db.ts(at)).param("summary", summary).update();
    }
}
