package com.datatrust.lineage;

import com.datatrust.catalogue.CatalogueService;
import com.datatrust.catalogue.DatasetRef;
import com.datatrust.common.Db;
import com.datatrust.lineage.LineageDtos.Edge;
import com.datatrust.lineage.LineageDtos.Graph;
import com.datatrust.lineage.LineageDtos.Node;
import com.datatrust.security.CurrentUser;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Lineage and change impact (FR-5). */
@Service
public class LineageService {

    private final LineageRepository repo;
    private final CatalogueService catalogue;
    private final Clock clock;

    public LineageService(LineageRepository repo, CatalogueService catalogue, Clock clock) {
        this.repo = repo;
        this.catalogue = catalogue;
        this.clock = clock;
    }

    /** Upstream and downstream nodes within {@code depth} hops of the dataset's node. */
    public Graph graph(CurrentUser user, String datasetId, int depth) {
        DatasetRef focus = catalogue.requireVisible(user, datasetId);
        var focusNode = repo.nodeForDataset(focus.id());
        if (focusNode.isEmpty()) {
            Node only = new Node("ds:" + focus.id(), focus.qualifiedName(), "dataset", focus.sourceSystem(), focus.id(),
                    focus.certificationStatus(), Db.round1(focus.qualityScore()));
            return new Graph(only.id(), List.of(only), List.of());
        }
        int hops = Math.max(1, Math.min(depth, 6));
        Set<String> nodeIds = new LinkedHashSet<>();
        Set<Edge> edges = new LinkedHashSet<>();
        String start = focusNode.get().id();
        nodeIds.add(start);
        // Walk upstream and downstream separately so siblings of the focus are not pulled in.
        walk(start, hops, true, nodeIds, edges);
        walk(start, hops, false, nodeIds, edges);
        Map<String, LineageRepository.NodeRow> rows = new HashMap<>();
        repo.nodes(nodeIds).forEach(n -> rows.put(n.id(), n));
        List<Node> nodes = new ArrayList<>();
        for (String id : nodeIds) {
            var n = rows.get(id);
            if (n == null) {
                continue;
            }
            String cert = null;
            Double score = null;
            if (n.datasetId() != null) {
                var ds = catalogue.find(n.datasetId()).orElse(null);
                if (ds != null) {
                    if (!catalogue.canSee(user, ds)) {
                        nodes.add(new Node(n.id(), "Restricted dataset", n.type(), null, null, null, null));
                        continue;
                    }
                    cert = ds.certificationStatus();
                    score = Db.round1(ds.qualityScore());
                }
            }
            nodes.add(new Node(n.id(), n.name(), n.type(), n.subtitle(), n.datasetId(), cert, score));
        }
        return new Graph(start, nodes, new ArrayList<>(edges));
    }

    private void walk(String start, int hops, boolean upstream, Set<String> nodeIds, Set<Edge> edges) {
        Set<String> frontier = Set.of(start);
        for (int i = 0; i < hops && !frontier.isEmpty(); i++) {
            Set<String> next = new LinkedHashSet<>();
            for (Edge e : repo.edgesTouching(frontier)) {
                if (upstream && frontier.contains(e.to())) {
                    edges.add(e);
                    if (nodeIds.add(e.from())) {
                        next.add(e.from());
                    }
                } else if (!upstream && frontier.contains(e.from())) {
                    edges.add(e);
                    if (nodeIds.add(e.to())) {
                        next.add(e.to());
                    }
                }
            }
            frontier = next;
        }
    }

    public List<LineageDtos.ImpactItem> impact(CurrentUser user, String datasetId) {
        return repo.impact(catalogue.requireVisible(user, datasetId).id());
    }

    public List<LineageDtos.Change> changes(CurrentUser user, String datasetId) {
        return repo.changes(catalogue.requireVisible(user, datasetId).id());
    }

    public boolean hasLineage(String datasetId) {
        return repo.hasLineage(datasetId);
    }

    public int downstreamCount(String datasetId) {
        return repo.impact(datasetId).size();
    }

    public void recordChange(String datasetId, String summary) {
        repo.addChange(datasetId, clock.instant(), summary);
    }
}
