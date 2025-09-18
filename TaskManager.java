import java.io.*;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

public class TaskManager {

    public static void main(String[] args) throws Exception {
        Map<Integer, Activity> activityMap;
        Map<String, TeamMember> teamMap;

        if (args.length >= 2) {
            try (FileReader taskFile = new FileReader(args[0])) {
                activityMap = loadActivities(taskFile);
            }
            try (FileReader resFile = new FileReader(args[1])) {
                teamMap = loadTeamMembers(resFile);
            }
        } else {
            String sampleTasks =
                    "1, Research phase, 20250915+0800, 20251010+1800\n" +
                    "2, Content development, 20251013+0800, 20251031+1159, 1\n" +
                    "3, Infra planning, 20251013+0800, 20251017+1800, 1\n" +
                    "4, Infra setup & testing, 20251017+0800, 20251031+1800, 3\n" +
                    "5, Deployment, 20251103+0900, 20251215+1700, 2, 4\n";
            String sampleResources =
                    "Ahmed, 1:50, 3:100, 4:100, 5:50\n" +
                    "Ayesha, 1:50, 2:50\n" +
                    "Mariyam, 1:100, 2:100, 5:100\n";

            activityMap = loadActivities(new StringReader(sampleTasks));
            teamMap = loadTeamMembers(new StringReader(sampleResources));
        }

        System.out.println("Loaded Activities:");
        activityMap.values().stream().sorted(Comparator.comparingInt(a -> a.id))
                .forEach(a -> System.out.printf("  %d: %s (%.2f hrs)\n", a.id, a.name, a.getDurationHours()));
        System.out.println();

        ProjectAnalysis result = evaluateCriticalPath(activityMap);
        List<Integer> criticalChain = extractCriticalPath(result);

        System.out.println("Expected Completion Time (UTC): " + result.projectDeadline);
        System.out.println("Critical Path (task IDs): " + criticalChain.stream().map(String::valueOf).collect(Collectors.joining(" -> ")));
        System.out.println();

        List<int[]> clashes = detectDependencyOverlaps(activityMap);
        if (clashes.isEmpty()) {
            System.out.println("No dependency-start violations detected.");
        } else {
            System.out.println("Dependency violations detected (TaskID -> DependencyID):");
            for (int[] pair : clashes) System.out.printf("  %d starts before %d ends\n", pair[0], pair[1]);
        }
        System.out.println();

        Map<String, Double> effortReport = calculateTeamEfforts(activityMap, teamMap);
        System.out.println("Total Hours by Team Member:");
        effortReport.forEach((name, hrs) -> System.out.printf("  %s : %.2f hrs\n", name, hrs));
        System.out.println();

        int sampleTaskId = 3;
        System.out.println("Assigned Team for Task " + sampleTaskId + ": " +
                String.join(", ", getTeamForTask(sampleTaskId, teamMap)));
    }

    // ------------ Domain Definitions ------------

    public static class Activity {
        public final int id;
        public final String name;
        public final Instant startTime, endTime;
        public final List<Integer> prerequisites = new ArrayList<>();

        public Activity(int id, String name, Instant start, Instant end) {
            this.id = id; this.name = name;
            this.startTime = start; this.endTime = end;
        }

        public double getDurationHours() {
            return Duration.between(startTime, endTime).toMillis() / 3600000.0;
        }
    }

    public static class TeamMember {
        public final String fullName;
        public final List<TaskAssignment> assignments = new ArrayList<>();

        public TeamMember(String name) { this.fullName = name; }
    }

    public static class TaskAssignment {
        public final int activityId;
        public final int percentage;

        public TaskAssignment(int id, int pct) {
            this.activityId = id;
            this.percentage = pct;
        }
    }

    // ------------ Parsing Functions ------------

    private static Instant parseDateTime(String ts) {
        int tzIndex = Math.max(ts.lastIndexOf('+'), ts.lastIndexOf('-'));
        if (tzIndex <= 7) throw new IllegalArgumentException("Invalid timestamp: " + ts);

        String datePart = ts.substring(0, tzIndex);
        String tzOffset = ts.substring(tzIndex);
        if (tzOffset.length() == 5)
            tzOffset = tzOffset.substring(0, 3) + ":" + tzOffset.substring(3);

        String year = datePart.substring(0, 4);
        String month = datePart.substring(4, 6);
        String day = datePart.substring(6, 8);
        String hour = datePart.length() >= 10 ? datePart.substring(8, 10) : "00";
        String minute = datePart.length() == 12 ? datePart.substring(10, 12) : "00";

        String isoFormat = String.format("%s-%s-%sT%s:%s:00%s", year, month, day, hour, minute, tzOffset);
        return OffsetDateTime.parse(isoFormat).toInstant();
    }

    private static Map<Integer, Activity> loadActivities(Reader source) throws IOException {
        BufferedReader reader = new BufferedReader(source);
        Map<Integer, Activity> map = new HashMap<>();
        String line;

        while ((line = reader.readLine()) != null) {
            if (line.trim().isEmpty()) continue;
            String[] parts = Arrays.stream(line.split(",")).map(String::trim).toArray(String[]::new);
            if (parts.length < 4) continue;

            int id = Integer.parseInt(parts[0]);
            String title = parts[1];
            Instant start = parseDateTime(parts[2]);
            Instant end = parseDateTime(parts[3]);
            Activity act = new Activity(id, title, start, end);

            for (int i = 4; i < parts.length; i++) {
                for (String dep : parts[i].split("\\s+")) {
                    if (!dep.isEmpty()) act.prerequisites.add(Integer.parseInt(dep));
                }
            }
            map.put(id, act);
        }
        return map;
    }

    private static Map<String, TeamMember> loadTeamMembers(Reader source) throws IOException {
        BufferedReader reader = new BufferedReader(source);
        Map<String, TeamMember> map = new LinkedHashMap<>();
        String line;

        while ((line = reader.readLine()) != null) {
            if (line.trim().isEmpty()) continue;
            String[] parts = Arrays.stream(line.split(",")).map(String::trim).toArray(String[]::new);
            if (parts.length < 2) continue;

            TeamMember member = new TeamMember(parts[0]);
            for (int i = 1; i < parts.length; i++) {
                String[] entry = parts[i].split(":");
                if (entry.length != 2) continue;
                int taskId = Integer.parseInt(entry[0]);
                int percent = Integer.parseInt(entry[1]);
                member.assignments.add(new TaskAssignment(taskId, percent));
            }
            map.put(member.fullName, member);
        }
        return map;
    }

    // ------------ Analysis Functions ------------

    public static class ProjectAnalysis {
        public final Map<Integer, Instant> earliestStartMap = new HashMap<>();
        public final Map<Integer, Integer> backtrack = new HashMap<>();
        public Instant projectDeadline = null;
        public int finalTaskId = -1;
    }

    public static ProjectAnalysis evaluateCriticalPath(Map<Integer, Activity> taskMap) {
        Map<Integer, List<Integer>> adjList = new HashMap<>();
        Map<Integer, Integer> inDegree = new HashMap<>();

        for (int id : taskMap.keySet()) {
            adjList.putIfAbsent(id, new ArrayList<>());
            inDegree.put(id, 0);
        }

        for (Activity a : taskMap.values()) {
            for (int dep : a.prerequisites) {
                adjList.get(dep).add(a.id);
                inDegree.put(a.id, inDegree.getOrDefault(a.id, 0) + 1);
            }
        }

        Queue<Integer> q = new ArrayDeque<>();
        for (var e : inDegree.entrySet()) if (e.getValue() == 0) q.add(e.getKey());

        List<Integer> sorted = new ArrayList<>();
        while (!q.isEmpty()) {
            int cur = q.poll();
            sorted.add(cur);
            for (int next : adjList.getOrDefault(cur, Collections.emptyList())) {
                inDegree.put(next, inDegree.get(next) - 1);
                if (inDegree.get(next) == 0) q.add(next);
            }
        }

        if (sorted.size() != taskMap.size())
            throw new IllegalStateException("Cycle detected in task dependencies!");

        ProjectAnalysis result = new ProjectAnalysis();

        for (Activity a : taskMap.values()) {
            result.earliestStartMap.put(a.id, a.startTime);
            result.backtrack.put(a.id, -1);
        }

        for (int current : sorted) {
            Activity currAct = taskMap.get(current);
            Instant est = result.earliestStartMap.get(current);
            Instant actualStart = est.isBefore(currAct.startTime) ? currAct.startTime : est;
            Instant finish = actualStart.plusMillis(Duration.between(currAct.startTime, currAct.endTime).toMillis());

            for (int next : adjList.getOrDefault(current, Collections.emptyList())) {
                Instant existing = result.earliestStartMap.get(next);
                if (finish.isAfter(existing)) {
                    result.earliestStartMap.put(next, finish);
                    result.backtrack.put(next, current);
                }
            }
        }

        Instant latest = Instant.EPOCH;
        int latestTask = -1;

        for (Activity a : taskMap.values()) {
            Instant est = result.earliestStartMap.get(a.id);
            Instant realStart = est.isBefore(a.startTime) ? a.startTime : est;
            Instant end = realStart.plusMillis(Duration.between(a.startTime, a.endTime).toMillis());
            if (end.isAfter(latest)) {
                latest = end;
                latestTask = a.id;
            }
        }

        result.projectDeadline = latest;
        result.finalTaskId = latestTask;
        return result;
    }

    public static List<Integer> extractCriticalPath(ProjectAnalysis analysis) {
        List<Integer> path = new ArrayList<>();
        for (int node = analysis.finalTaskId; node != -1; node = analysis.backtrack.getOrDefault(node, -1)) {
            path.add(node);
        }
        Collections.reverse(path);
        return path;
    }

    public static List<int[]> detectDependencyOverlaps(Map<Integer, Activity> activities) {
        List<int[]> conflicts = new ArrayList<>();
        for (Activity a : activities.values()) {
            for (int dep : a.prerequisites) {
                Activity d = activities.get(dep);
                if (a.startTime.isBefore(d.endTime)) conflicts.add(new int[]{a.id, dep});
            }
        }
        return conflicts;
    }

    public static List<String> getTeamForTask(int activityId, Map<String, TeamMember> teamMap) {
        List<String> team = new ArrayList<>();
        for (TeamMember m : teamMap.values()) {
            for (TaskAssignment t : m.assignments) {
                if (t.activityId == activityId && t.percentage > 0) {
                    team.add(m.fullName);
                    break;
                }
            }
        }
        return team;
    }

    public static Map<String, Double> calculateTeamEfforts(Map<Integer, Activity> activityMap, Map<String, TeamMember> teamMap) {
        Map<String, Double> effort = new LinkedHashMap<>();
        for (TeamMember m : teamMap.values()) {
            double sum = 0.0;
            for (TaskAssignment ta : m.assignments) {
                Activity act = activityMap.get(ta.activityId);
                if (act != null) {
                    sum += act.getDurationHours() * (ta.percentage / 100.0);
                }
            }
            effort.put(m.fullName, sum);
        }
        return effort;
    }
}
