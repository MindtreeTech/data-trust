package com.datatrust.common.person;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** People picker (issue assignment). Returns ids, names and teams only. */
@RestController
@RequestMapping("/api/v1/people")
@Tag(name = "Identity")
public class PeopleController {

    public record PersonDto(String id, String name, String team) {
    }

    private final PersonService people;

    public PeopleController(PersonService people) {
        this.people = people;
    }

    @GetMapping
    public List<PersonDto> search(@RequestParam(required = false) String q) {
        return people.search(q).stream()
                .filter(p -> !"p-pipeline".equals(p.id()))
                .map(p -> new PersonDto(p.id(), p.displayName(), p.team())).toList();
    }
}
