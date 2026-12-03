package io.casehub.rule.language.testmodel;

import java.util.List;

public class Household {
    private final List<Person> members;
    private final List<Person> neighbors;

    public Household(List<Person> members, List<Person> neighbors) {
        this.members = members;
        this.neighbors = neighbors;
    }

    public List<Person> getMembers() { return members; }
    public List<Person> getNeighbors() { return neighbors; }
}
