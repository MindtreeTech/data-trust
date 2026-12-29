package com.datatrust.lineage;

import java.time.Instant;
import java.util.List;

public final class LineageDtos {

    private LineageDtos() {
    }

    public record Node(String id, String name, String type, String subtitle, String datasetId, String certification,
            Double qualityScore) {
    }

    public record Edge(String from, String to) {
    }

    public record Graph(String focus, List<Node> nodes, List<Edge> edges) {
    }

    public record ImpactItem(String asset, String type, String owner, int users30d) {
    }

    public record Change(Instant at, String summary) {
    }
}
