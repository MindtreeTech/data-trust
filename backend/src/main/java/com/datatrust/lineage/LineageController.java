package com.datatrust.lineage;

import com.datatrust.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/datasets/{id}")
@Tag(name = "Lineage")
public class LineageController {

    private final LineageService lineage;
    private final CurrentUserProvider users;

    public LineageController(LineageService lineage, CurrentUserProvider users) {
        this.lineage = lineage;
        this.users = users;
    }

    @GetMapping("/lineage")
    public LineageDtos.Graph lineage(@PathVariable String id, @RequestParam(defaultValue = "2") int depth) {
        return lineage.graph(users.current(), id, depth);
    }

    @GetMapping("/impact")
    public List<LineageDtos.ImpactItem> impact(@PathVariable String id) {
        return lineage.impact(users.current(), id);
    }

    @GetMapping("/changes")
    public List<LineageDtos.Change> changes(@PathVariable String id) {
        return lineage.changes(users.current(), id);
    }
}
