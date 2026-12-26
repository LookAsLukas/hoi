import javax.xml.stream.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public class PeopleProcessor {
    static final String PARENTS = "parents";
    static final String CHILDREN = "children";
    static final String SIBLINGS = "siblings";
    static final String SPOUSES = "spouses";

    static Map<String, Person> people = new LinkedHashMap<>();
    static Map<String, Set<String>> nameToIds = new HashMap<>();
    static Map<String, String> unresolvedNames = new HashMap<>();

    record RawFact(String role, String value) {}

    record RawEntry(
            String id,
            Set<String> firstNames,
            Set<String> lastNames,
            Set<String> fullNames,
            Set<String> genders,
            Set<String> childCounts,
            Set<String> siblingCounts,
            List<RawFact> facts) {}

    record RelationGraph(
            Map<String, String> parents,
            Map<String, String> children,
            Map<String, String> siblings,
            Map<String, String> spouses) {
        RelationGraph() {
            this(new TreeMap<>(), new TreeMap<>(), new TreeMap<>(), new TreeMap<>());
        }

        Map<String, String> map(String category) {
            if (PARENTS.equals(category)) return parents;
            if (CHILDREN.equals(category)) return children;
            if (SIBLINGS.equals(category)) return siblings;
            if (SPOUSES.equals(category)) return spouses;
            throw new IllegalArgumentException("Unknown category: " + category);
        }
    }

    record Person(
            String id,
            Set<String> firstNames,
            Set<String> lastNames,
            Set<String> fullNames,
            Set<String> genders,
            Set<String> childCounts,
            Set<String> siblingCounts,
            List<RawFact> facts,
            RelationGraph rel) {
        static Person create(String id) {
            return new Person(
                    id,
                    new LinkedHashSet<>(),
                    new LinkedHashSet<>(),
                    new LinkedHashSet<>(),
                    new LinkedHashSet<>(),
                    new LinkedHashSet<>(),
                    new LinkedHashSet<>(),
                    new ArrayList<>(),
                    new RelationGraph());
        }
    }

    record RoleInfo(String category, String hint) {}

    record PendingFact(
            Person source,
            String category,
            String hint,
            String rawName,
            Set<String> candidates) {}

    public static void main(String[] args) throws Exception {
        String input = args.length > 0 ? args[0] : "people.xml";
        String output = args.length > 1 ? args[1] : "people-out.xml";

        String rootCount = pass1(input);
        List<Person> unresolved = pass2(input);
        resolveKnownRelations();

        List<String> errors = validate(rootCount);
        if (!errors.isEmpty()) {
            System.err.println("Validation failed with " + errors.size() + " error(s):");
            for (String error : errors) {
                System.err.println("  " + error);
            }
            System.exit(1);
        }

        writeOutput(output, unresolved);
        System.out.println("Wrote " + output + ": " + people.size() + " resolved people, "
                + unresolved.size() + " unresolved entries.");
    }

    static XMLInputFactory newFactory() {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.IS_COALESCING, Boolean.TRUE);
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, Boolean.FALSE);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, Boolean.FALSE);
        return factory;
    }

    static String pass1(String input) throws Exception {
        String rootCount = null;
        try (InputStream in = Files.newInputStream(Paths.get(input))) {
            XMLStreamReader reader = newFactory().createXMLStreamReader(in, "UTF-8");
            try {
                while (reader.hasNext()) {
                    int event = reader.next();
                    if (event != XMLStreamConstants.START_ELEMENT) continue;
                    String tag = reader.getLocalName();
                    if ("people".equals(tag)) {
                        rootCount = attr(reader, "count");
                    } else if ("person".equals(tag)) {
                        RawEntry raw = parsePerson(reader);
                        if (!isEmpty(raw.id())) {
                            Person person = people.get(raw.id());
                            if (person == null) {
                                person = Person.create(raw.id());
                                people.put(raw.id(), person);
                            }
                            person.firstNames().addAll(raw.firstNames());
                            person.lastNames().addAll(raw.lastNames());
                            person.fullNames().addAll(raw.fullNames());
                            person.genders().addAll(raw.genders());
                        }
                    }
                }
            } finally {
                reader.close();
            }
        }

        for (Person person : people.values()) {
            completeNames(person);
        }
        buildNameDirectory();
        return rootCount;
    }

    static List<Person> pass2(String input) throws Exception {
        List<Person> unresolved = new ArrayList<>();
        try (InputStream in = Files.newInputStream(Paths.get(input))) {
            XMLStreamReader reader = newFactory().createXMLStreamReader(in, "UTF-8");
            try {
                while (reader.hasNext()) {
                    int event = reader.next();
                    if (event != XMLStreamConstants.START_ELEMENT) continue;
                    if (!"person".equals(reader.getLocalName())) continue;

                    RawEntry raw = parsePerson(reader);
                    Person person = null;

                    if (!isEmpty(raw.id())) {
                        person = people.get(raw.id());
                    } else {
                        String fullName = entryFullName(raw);
                        if (!fullName.isEmpty()) {
                            Set<String> ids = nameToIds.get(fullName.toLowerCase(Locale.ROOT));
                            if (ids != null && ids.size() == 1) {
                                person = people.get(ids.iterator().next());
                            }
                        }
                        if (person == null) {
                            Person separate = Person.create(null);
                            separate.firstNames().addAll(raw.firstNames());
                            separate.lastNames().addAll(raw.lastNames());
                            separate.fullNames().addAll(raw.fullNames());
                            separate.genders().addAll(raw.genders());
                            separate.facts().addAll(raw.facts());
                            completeNames(separate);
                            resolveSeparateRelations(separate);
                            unresolved.add(separate);
                            continue;
                        }
                    }

                    person.firstNames().addAll(raw.firstNames());
                    person.lastNames().addAll(raw.lastNames());
                    person.fullNames().addAll(raw.fullNames());
                    person.genders().addAll(raw.genders());
                    person.childCounts().addAll(raw.childCounts());
                    person.siblingCounts().addAll(raw.siblingCounts());
                    person.facts().addAll(raw.facts());
                }
            } finally {
                reader.close();
            }
        }

        for (Person person : people.values()) {
            completeNames(person);
        }
        return unresolved;
    }

    static RawEntry parsePerson(XMLStreamReader reader) throws XMLStreamException {
        String entryId = attr(reader, "id");
        entryId = isEmpty(entryId) ? null : norm(entryId);

        Set<String> firstNames = new LinkedHashSet<>();
        Set<String> lastNames = new LinkedHashSet<>();
        Set<String> fullNames = new LinkedHashSet<>();
        Set<String> genders = new LinkedHashSet<>();
        Set<String> childCounts = new LinkedHashSet<>();
        Set<String> siblingCounts = new LinkedHashSet<>();
        List<RawFact> facts = new ArrayList<>();

        String name = attr(reader, "name");
        if (!isEmpty(name)) addNorm(fullNames, name);

        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.END_ELEMENT && "person".equals(reader.getLocalName())) {
                break;
            }
            if (event != XMLStreamConstants.START_ELEMENT) continue;

            String tag = reader.getLocalName();
            switch (tag) {
                case "id": {
                    String value = leafText(reader, "value");
                    if (!value.isEmpty()) entryId = value;
                    break;
                }
                case "fullname":
                    parseFullName(reader, firstNames, lastNames, fullNames);
                    break;
                case "firstname": {
                    String value = leafText(reader, "value");
                    if (!value.isEmpty()) addNorm(firstNames, value);
                    break;
                }
                case "surname":
                case "family-name": {
                    String value = leafText(reader, "value");
                    if (!value.isEmpty()) addNorm(lastNames, value);
                    break;
                }
                case "gender": {
                    String value = leafText(reader, "value");
                    String gender = normalizeGender(value);
                    if (gender != null) genders.add(gender);
                    break;
                }
                case "parent":
                case "father":
                case "mother": {
                    String value = leafText(reader, "value");
                    if (!value.isEmpty() && !"UNKNOWN".equalsIgnoreCase(value)) {
                        facts.add(new RawFact(tag, value));
                    }
                    break;
                }
                case "wife":
                case "husband":
                case "spouce":
                case "spouse": {
                    String role = "spouce".equals(tag) ? "spouse" : tag;
                    String value = leafText(reader, "value");
                    if (!value.isEmpty()
                            && !"UNKNOWN".equalsIgnoreCase(value)
                            && !"NONE".equalsIgnoreCase(value)) {
                        facts.add(new RawFact(role, value));
                    }
                    break;
                }
                case "children":
                    parseChildren(reader, facts);
                    break;
                case "siblings":
                    parseSiblings(reader, facts);
                    break;
                case "children-number": {
                    String value = leafText(reader, "value");
                    if (!value.isEmpty()) childCounts.add(value);
                    break;
                }
                case "siblings-number": {
                    String value = leafText(reader, "value");
                    if (!value.isEmpty()) siblingCounts.add(value);
                    break;
                }
                default:
                    skipElement(reader);
                    break;
            }
        }

        if (firstNames.size() == 1 && lastNames.size() == 1) {
            addNorm(fullNames, firstNames.iterator().next() + " " + lastNames.iterator().next());
        }
        return new RawEntry(
                entryId, firstNames, lastNames, fullNames, genders,
                childCounts, siblingCounts, facts);
    }

    static void parseFullName(
            XMLStreamReader reader,
            Set<String> firstNames,
            Set<String> lastNames,
            Set<String> fullNames) throws XMLStreamException {
        String first = null;
        String family = null;
        int depth = 1;
        while (depth > 0 && reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                String tag = reader.getLocalName();
                if ("first".equals(tag) || "family".equals(tag)) {
                    String value = leafText(reader, "value");
                    if ("first".equals(tag)) first = value;
                    else family = value;
                } else {
                    skipElement(reader);
                }
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
            }
        }
        if (!isEmpty(first)) addNorm(firstNames, first);
        if (!isEmpty(family)) addNorm(lastNames, family);
        if (!isEmpty(first) && !isEmpty(family)) addNorm(fullNames, first + " " + family);
    }

    static void parseChildren(XMLStreamReader reader, List<RawFact> facts) throws XMLStreamException {
        int depth = 1;
        while (depth > 0 && reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                String tag = reader.getLocalName();
                String id = attr(reader, "id");
                String value = attr(reader, "value");
                String text = reader.getElementText();
                String target = !isEmpty(id) ? id : (!isEmpty(value) ? value : text);
                target = norm(target);
                if (!target.isEmpty()) facts.add(new RawFact(tag, target));
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
            }
        }
    }

    static void parseSiblings(XMLStreamReader reader, List<RawFact> facts) throws XMLStreamException {
        String values = attr(reader, "val");
        if (!isEmpty(values)) {
            for (String value : values.trim().split("\\s+")) {
                String normalized = norm(value);
                if (!normalized.isEmpty()) facts.add(new RawFact("sibling", normalized));
            }
        }
        int depth = 1;
        while (depth > 0 && reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                String tag = reader.getLocalName();
                String value = norm(reader.getElementText());
                if (!value.isEmpty()) facts.add(new RawFact(tag, value));
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                depth--;
            }
        }
    }

    static void resolveSeparateRelations(Person person) {
        for (RawFact fact : person.facts()) {
            RoleInfo info = roleInfo(fact.role());
            String value = norm(fact.value());
            String targetKey;
            if (isPid(value)) {
                targetKey = value;
            } else {
                Set<String> ids = nameToIds.get(value.toLowerCase(Locale.ROOT));
                if (ids != null && ids.size() == 1) {
                    targetKey = ids.iterator().next();
                } else {
                    targetKey = nameEndpoint(value);
                }
            }
            putRelation(person.rel().map(info.category()), targetKey, info.hint());
        }
    }

    static void resolveKnownRelations() {
        List<PendingFact> pending = new ArrayList<>();

        for (Person person : people.values()) {
            for (RawFact fact : person.facts()) {
                RoleInfo info = roleInfo(fact.role());
                String value = norm(fact.value());
                if (isPid(value)) {
                    addRelation(person, info.category(), value, info.hint());
                    continue;
                }

                Set<String> ids = nameToIds.get(value.toLowerCase(Locale.ROOT));
                if (ids == null || ids.isEmpty()) {
                    addRelation(person, info.category(), nameEndpoint(value), info.hint());
                } else if (ids.size() == 1) {
                    addRelation(person, info.category(), ids.iterator().next(), info.hint());
                } else {
                    pending.add(new PendingFact(person, info.category(), info.hint(),
                            value, new HashSet<>(ids)));
                }
            }
        }

        boolean changed = true;
        while (changed) {
            changed = false;
            List<PendingFact> next = new ArrayList<>();
            for (PendingFact fact : pending) {
                Set<String> context = contextualCandidates(fact);
                if (context.size() == 1) {
                    addRelation(fact.source(), fact.category(), context.iterator().next(), fact.hint());
                    changed = true;
                } else {
                    next.add(fact);
                }
            }
            pending = next;
        }

        for (PendingFact fact : pending) {
            addRelation(fact.source(), fact.category(), nameEndpoint(fact.rawName()), fact.hint());
        }
    }

    static Set<String> contextualCandidates(PendingFact fact) {
        Set<String> result = new LinkedHashSet<>();
        Map<String, String> sourceRelations = fact.source().rel().map(fact.category());
        for (String candidateId : fact.candidates()) {
            boolean matches = sourceRelations.containsKey(candidateId);
            Person candidate = people.get(candidateId);
            if (!matches && candidate != null) {
                if (CHILDREN.equals(fact.category())) {
                    matches = candidate.rel().parents().containsKey(fact.source().id());
                } else if (PARENTS.equals(fact.category())) {
                    matches = candidate.rel().children().containsKey(fact.source().id());
                } else if (SIBLINGS.equals(fact.category())) {
                    matches = candidate.rel().siblings().containsKey(fact.source().id());
                } else if (SPOUSES.equals(fact.category())) {
                    matches = candidate.rel().spouses().containsKey(fact.source().id());
                }
            }
            if (matches) result.add(candidateId);
        }
        return result;
    }

    static void addRelation(Person source, String category, String targetKey, String hint) {
        if (source.id() != null && source.id().equals(targetKey)) return;
        putRelation(source.rel().map(category), targetKey, hint);

        if (source.id() != null && isPid(targetKey)) {
            Person target = people.get(targetKey);
            if (target != null) {
                String reverse;
                if (CHILDREN.equals(category)) reverse = PARENTS;
                else if (PARENTS.equals(category)) reverse = CHILDREN;
                else if (SIBLINGS.equals(category)) reverse = SIBLINGS;
                else reverse = SPOUSES;
                putRelation(target.rel().map(reverse), source.id(), null);
            }
        }
    }

    static void putRelation(Map<String, String> relations, String targetKey, String hint) {
        if (!relations.containsKey(targetKey)) {
            relations.put(targetKey, hint);
        } else {
            String oldHint = relations.get(targetKey);
            if (!isSpecificHint(oldHint) && isSpecificHint(hint)) {
                relations.put(targetKey, hint);
            }
        }
    }

    static boolean isSpecificHint(String hint) {
        return hint != null && !hint.isEmpty();
    }

    static RoleInfo roleInfo(String role) {
        switch (role) {
            case "parent": return new RoleInfo(PARENTS, null);
            case "father": return new RoleInfo(PARENTS, "father");
            case "mother": return new RoleInfo(PARENTS, "mother");
            case "child": return new RoleInfo(CHILDREN, null);
            case "son": return new RoleInfo(CHILDREN, "son");
            case "daughter": return new RoleInfo(CHILDREN, "daughter");
            case "sibling": return new RoleInfo(SIBLINGS, null);
            case "brother": return new RoleInfo(SIBLINGS, "brother");
            case "sister": return new RoleInfo(SIBLINGS, "sister");
            case "spouse": return new RoleInfo(SPOUSES, null);
            case "husband": return new RoleInfo(SPOUSES, "husband");
            case "wife": return new RoleInfo(SPOUSES, "wife");
            default: throw new IllegalArgumentException("Unknown relation role: " + role);
        }
    }

    static void buildNameDirectory() {
        nameToIds.clear();
        for (Person person : people.values()) {
            for (String fullName : person.fullNames()) {
                String key = fullName.toLowerCase(Locale.ROOT);
                nameToIds.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(person.id());
            }
        }
    }

    static void completeNames(Person person) {
        if (person.firstNames().isEmpty() || person.lastNames().isEmpty()) {
            if (!person.fullNames().isEmpty()) {
                String fullName = person.fullNames().iterator().next();
                int space = fullName.indexOf(' ');
                String first = space < 0 ? fullName : fullName.substring(0, space);
                String last = space < 0 ? "" : fullName.substring(space + 1);
                if (person.firstNames().isEmpty() && !isEmpty(first)) {
                    addNorm(person.firstNames(), first);
                }
                if (person.lastNames().isEmpty() && !isEmpty(last)) {
                    addNorm(person.lastNames(), last);
                }
            }
        }
        if (person.firstNames().size() == 1 && person.lastNames().size() == 1) {
            addNorm(person.fullNames(),
                    person.firstNames().iterator().next() + " " + person.lastNames().iterator().next());
        }
    }

    static String entryFullName(RawEntry entry) {
        if (!entry.fullNames().isEmpty()) return entry.fullNames().iterator().next();
        if (entry.firstNames().size() == 1 && entry.lastNames().size() == 1) {
            return norm(entry.firstNames().iterator().next() + " " + entry.lastNames().iterator().next());
        }
        return "";
    }

    static List<String> validate(String rootCount) {
        List<String> errors = new ArrayList<>();

        if (rootCount != null) {
            try {
                int expected = Integer.parseInt(rootCount.trim());
                if (expected != people.size()) {
                    errors.add("Root count=" + expected + " but found " + people.size()
                            + " unique person IDs in the input");
                }
            } catch (NumberFormatException e) {
                errors.add("Root count is not an integer: " + rootCount);
            }
        }

        for (Person person : people.values()) {
            if (person.firstNames().size() > 1) {
                errors.add(person.id() + ": conflicting first names " + person.firstNames());
            }
            if (person.lastNames().size() > 1) {
                errors.add(person.id() + ": conflicting last names " + person.lastNames());
            }
            if (person.genders().size() > 1) {
                errors.add(person.id() + ": conflicting genders " + person.genders());
            }
            validateRelationGenders(person, person.rel().parents(), errors);
            validateRelationGenders(person, person.rel().children(), errors);
            validateRelationGenders(person, person.rel().siblings(), errors);
            validateRelationGenders(person, person.rel().spouses(), errors);
            validateCount(person, person.childCounts(), person.rel().children().size(),
                    "children-number", "child relation(s)", errors);
            validateCount(person, person.siblingCounts(), person.rel().siblings().size(),
                    "siblings-number", "sibling relation(s)", errors);
        }
        return errors;
    }

    static void validateRelationGenders(Person person, Map<String, String> relations,
                                        List<String> errors) {
        for (Map.Entry<String, String> entry : relations.entrySet()) {
            String hint = entry.getValue();
            String expectedGender = expectedGender(hint);
            if (expectedGender == null) continue;

            String targetKey = entry.getKey();
            if (!isPid(targetKey)) continue;
            Person target = people.get(targetKey);
            if (target == null || target.genders().size() != 1) continue;

            String actualGender = target.genders().iterator().next();
            if (!expectedGender.equals(actualGender)) {
                errors.add(person.id() + ": relation to " + targetKey + " says " + hint
                        + ", but " + targetKey + "'s gender is " + actualGender);
            }
        }
    }

    static String expectedGender(String hint) {
        if (hint == null) return null;
        switch (hint) {
            case "father":
            case "son":
            case "brother":
            case "husband":
                return "male";
            case "mother":
            case "daughter":
            case "sister":
            case "wife":
                return "female";
            default:
                return null;
        }
    }

    static void validateCount(Person person, Set<String> markers, int actual,
                              String markerName, String actualName, List<String> errors) {
        if (markers.size() > 1) {
            errors.add(person.id() + ": conflicting " + markerName + " values " + markers);
            return;
        }
        if (markers.isEmpty()) return;

        String value = markers.iterator().next();
        try {
            int expected = Integer.parseInt(value);
            if (expected != actual) {
                errors.add(person.id() + ": " + markerName + "=" + expected
                        + " but found " + actual + " " + actualName);
            }
        } catch (NumberFormatException e) {
            errors.add(person.id() + ": invalid " + markerName + " value " + value);
        }
    }

    static void writeOutput(String output, List<Person> unresolved) throws IOException {
        int total = people.size() + unresolved.size();
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(
                Paths.get(output), StandardCharsets.UTF_8))) {
            out.println("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
            out.println("<people count=\"" + total + "\">");
            for (Person person : people.values()) {
                writePerson(out, person);
            }
            for (Person person : unresolved) {
                writePerson(out, person);
            }
            out.println("</people>");
        }
    }

    static void writePerson(PrintWriter out, Person person) {
        if (person.id() != null) {
            out.println("  <person id=\"" + escapeAttr(person.id()) + "\">");
        } else {
            out.println("  <person>");
        }

        String firstName = firstValue(person.firstNames());
        if (firstName != null) writeLeaf(out, "    ", "firstName", firstName);
        String lastName = firstValue(person.lastNames());
        if (lastName != null) writeLeaf(out, "    ", "lastName", lastName);
        String gender = firstValue(person.genders());
        if (gender != null) writeLeaf(out, "    ", "gender", gender);

        for (Map.Entry<String, String> entry : person.rel().spouses().entrySet()) {
            writeRelation(out, "    ", spouseTerm(entry.getKey(), entry.getValue()),
                    entry.getKey(), entry.getValue());
        }

        if (!person.rel().parents().isEmpty()) {
            out.println("    <parents>");
            for (Map.Entry<String, String> entry : person.rel().parents().entrySet()) {
                writeRelation(out, "      ", parentTerm(entry.getKey(), entry.getValue()),
                        entry.getKey(), entry.getValue());
            }
            out.println("    </parents>");
        }

        if (!person.rel().children().isEmpty()) {
            out.println("    <children>");
            for (Map.Entry<String, String> entry : person.rel().children().entrySet()) {
                writeRelation(out, "      ", childTerm(entry.getKey(), entry.getValue()),
                        entry.getKey(), entry.getValue());
            }
            out.println("    </children>");
        }

        if (!person.rel().siblings().isEmpty()) {
            out.println("    <siblings>");
            for (Map.Entry<String, String> entry : person.rel().siblings().entrySet()) {
                writeRelation(out, "      ", siblingTerm(entry.getKey(), entry.getValue()),
                        entry.getKey(), entry.getValue());
            }
            out.println("    </siblings>");
        }

        out.println("  </person>");
    }

    static String parentTerm(String targetKey, String hint) {
        String gender = targetGender(targetKey);
        if ("male".equals(gender)) return "father";
        if ("female".equals(gender)) return "mother";
        if ("father".equals(hint) || "mother".equals(hint)) return hint;
        return "parent";
    }

    static String childTerm(String targetKey, String hint) {
        String gender = targetGender(targetKey);
        if ("male".equals(gender)) return "son";
        if ("female".equals(gender)) return "daughter";
        if ("son".equals(hint) || "daughter".equals(hint)) return hint;
        return "child";
    }

    static String siblingTerm(String targetKey, String hint) {
        String gender = targetGender(targetKey);
        if ("male".equals(gender)) return "brother";
        if ("female".equals(gender)) return "sister";
        if ("brother".equals(hint) || "sister".equals(hint)) return hint;
        return "sibling";
    }

    static String spouseTerm(String targetKey, String hint) {
        String gender = targetGender(targetKey);
        if ("male".equals(gender)) return "husband";
        if ("female".equals(gender)) return "wife";
        if ("husband".equals(hint) || "wife".equals(hint)) return hint;
        return "spouse";
    }

    static String targetGender(String targetKey) {
        if (!isPid(targetKey)) return null;
        Person target = people.get(targetKey);
        if (target == null || target.genders().isEmpty()) return null;
        return target.genders().iterator().next();
    }

    static String displayName(String targetKey) {
        if (isPid(targetKey)) {
            Person target = people.get(targetKey);
            if (target != null) return fullName(target);
            return targetKey;
        }
        if (targetKey.startsWith("?")) {
            String lower = targetKey.substring(1);
            String display = unresolvedNames.get(lower);
            return display != null ? display : lower;
        }
        return targetKey;
    }

    static String fullName(Person person) {
        if (!person.firstNames().isEmpty() && !person.lastNames().isEmpty()) {
            return person.firstNames().iterator().next() + " " + person.lastNames().iterator().next();
        }
        if (!person.fullNames().isEmpty()) return person.fullNames().iterator().next();
        if (!person.firstNames().isEmpty()) return person.firstNames().iterator().next();
        if (!person.lastNames().isEmpty()) return person.lastNames().iterator().next();
        return person.id() != null ? person.id() : "";
    }

    static void writeRelation(PrintWriter out, String indent, String term,
                              String targetKey, String hint) {
        String name = displayName(targetKey);
        String idAttr = isPid(targetKey) && people.containsKey(targetKey)
                ? " id=\"" + escapeAttr(targetKey) + "\"" : "";
        out.println(indent + "<" + term + idAttr + ">" + escapeText(name) + "</" + term + ">");
    }

    static void writeLeaf(PrintWriter out, String indent, String tag, String value) {
        out.println(indent + "<" + tag + ">" + escapeText(value) + "</" + tag + ">");
    }

    static String firstValue(Set<String> values) {
        return values.isEmpty() ? null : values.iterator().next();
    }

    static String normalizeGender(String value) {
        if (value == null) return null;
        String normalized = norm(value).toLowerCase(Locale.ROOT);
        if (normalized.equals("m") || normalized.equals("male")) return "male";
        if (normalized.equals("f") || normalized.equals("female")) return "female";
        return normalized.isEmpty() ? null : normalized;
    }

    static String nameEndpoint(String displayName) {
        String normalized = norm(displayName);
        String lower = normalized.toLowerCase(Locale.ROOT);
        if (!unresolvedNames.containsKey(lower)) {
            unresolvedNames.put(lower, normalized);
        }
        return "?" + lower;
    }

    static String attr(XMLStreamReader reader, String name) {
        for (int i = 0; i < reader.getAttributeCount(); i++) {
            if (name.equals(reader.getAttributeLocalName(i))) {
                return reader.getAttributeValue(i);
            }
        }
        return null;
    }

    static String leafText(XMLStreamReader reader, String attributeName) throws XMLStreamException {
        String fromAttribute = attributeName != null ? attr(reader, attributeName) : null;
        String fromText = reader.getElementText();
        String value = norm(fromAttribute);
        if (value.isEmpty()) value = norm(fromText);
        return value;
    }

    static void skipElement(XMLStreamReader reader) throws XMLStreamException {
        int depth = 1;
        while (depth > 0 && reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) depth++;
            else if (event == XMLStreamConstants.END_ELEMENT) depth--;
        }
    }

    static String norm(String value) {
        if (value == null) return "";
        StringBuilder result = new StringBuilder();
        boolean pendingSpace = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c)) {
                if (result.length() > 0) pendingSpace = true;
            } else {
                if (pendingSpace) {
                    result.append(' ');
                    pendingSpace = false;
                }
                result.append(c);
            }
        }
        return result.toString();
    }

    static void addNorm(Set<String> target, String value) {
        String normalized = norm(value);
        if (!normalized.isEmpty()) target.add(normalized);
    }

    static boolean isEmpty(String value) {
        return value == null || value.trim().isEmpty();
    }

    static boolean isPid(String value) {
        if (value == null || value.length() < 2 || value.charAt(0) != 'P') return false;
        for (int i = 1; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) return false;
        }
        return true;
    }

    static String escapeText(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    static String escapeAttr(String value) {
        return escapeText(value)
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
