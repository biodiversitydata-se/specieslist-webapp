package au.org.ala.names.ws.client;

import au.org.ala.names.ws.api.NameUsageMatch;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.*;

/**
 * Client for GBIF's "searchNames" operation: GET taxon/search/{datasetKey}.
 * Thread safe.
 */
public class GBIFTaxonSearchClient {
    private static final Logger log = LoggerFactory.getLogger(GBIFTaxonSearchClient.class);

    public static final String DEFAULT_BASE_URL = "https://api.gbif.org/v2/";

    public enum SearchContent { SCIENTIFIC, AUTHORSHIP, VERNACULAR }

    /** Preferred vernacular name languages (ISO 639), best first. */
    private static final List<String> LANGUAGES = Arrays.asList("swe", "eng");

    private final OkHttpClient http;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpUrl baseUrl;
    private final String datasetKey;

    public GBIFTaxonSearchClient(OkHttpClient http, String datasetKey) {
        this(http, DEFAULT_BASE_URL, datasetKey);
    }

    public GBIFTaxonSearchClient(OkHttpClient http, String baseUrl, String datasetKey) {
        this.http = Objects.requireNonNull(http);
        this.baseUrl = Objects.requireNonNull(HttpUrl.parse(baseUrl), "Invalid base URL");
        this.datasetKey = Objects.requireNonNull(datasetKey);
    }

    /**
     * Search name usages. All parameters are optional.
     *
     * @param q             free text query
     * @param taxonID       restricts the search to the classification of this taxon
     * @param searchContent fields searched by q; the server default is SCIENTIFIC
     */
    public List<NameUsageMatch> search(String q, String taxonID, Set<SearchContent> searchContent) {
        HttpUrl.Builder url = baseUrl.newBuilder();
        // Drop the empty segment left by a trailing slash
        if (baseUrl.pathSegments().get(baseUrl.pathSize() - 1).isEmpty()) {
            url.removePathSegment(baseUrl.pathSize() - 1);
        }
        url.addPathSegment("taxon").addPathSegment("search").addPathSegment(datasetKey);
        url.addQueryParameter("extinct", "false");
        if (q != null) url.addQueryParameter("q", q);
        if (taxonID != null) url.addQueryParameter("taxonID", taxonID);
        if (searchContent != null) {
            for (SearchContent content : searchContent) {
                url.addQueryParameter("searchContent", content.name());
            }
        }

        log.warn("Search url: {}", url.build());
        Request request = new Request.Builder().url(url.build())
                .header("Accept", "application/json").build();
        try (Response response = http.newCall(request).execute()) {
            ResponseBody body = response.body();
            String text = body == null ? "" : body.string();
            if (!response.isSuccessful()) {
                throw new IOException("GBIF returned HTTP " + response.code()
                        + " for " + request.url() + ": " + text);
            }
            JsonNode results = mapper.readTree(text).path("results");
            if (!results.isArray()) {
                throw new IOException("Unexpected response, no results array: " + text);
            }
            List<NameUsageMatch> matches = new ArrayList<>();
            for (JsonNode result : results) {
                matches.add(toMatch(result, q));
            }
            return matches;
        } catch (IOException e) {
            throw new RuntimeException("Failed to search GBIF for " + q, e);
        }
    }

    /** The top ranked result, or {@link NameUsageMatch#FAIL} if there is none. */
    public NameUsageMatch searchFirst(String q, String taxonID, Set<SearchContent> searchContent) {
        List<NameUsageMatch> matches = search(q, taxonID, searchContent);
        return matches.isEmpty() ? NameUsageMatch.FAIL : matches.get(0);
    }

    public NameUsageMatch searchScientificName(String scientificName) {
        return searchFirst(scientificName, null, null);
    }

    public NameUsageMatch searchVernacularName(String vernacularName) {
        return searchFirst(vernacularName, null, Collections.singleton(SearchContent.VERNACULAR));
    }

    public NameUsageMatch searchTaxonID(String taxonID) {
        return searchFirst(null, taxonID, null);
    }

    private NameUsageMatch toMatch(JsonNode result, String q) {
        String status = normalise(text(result, "taxonomicStatus"));
        boolean synonym = status != null
                && (status.contains("SYNONYM") || status.equals("MISAPPLIED"));

        // Rank name -> usage, from the higher classification
        Map<String, JsonNode> lineage = new HashMap<>();
        JsonNode accepted = null;
        String acceptedID = text(result, "acceptedNameUsageID");
        for (JsonNode usage : result.path("classification")) {
            lineage.put(normalise(text(usage, "taxonRank")), usage);
            if (synonym && acceptedID != null && acceptedID.equals(text(usage, "taxonID"))) {
                accepted = usage;
            }
        }

        // As in ALA, a synonym is reported as its accepted taxon, when we have it
        JsonNode taxon = accepted != null ? accepted : result;
        String rank = normalise(text(taxon, "taxonRank"));
        if (!synonym) {
            lineage.put(rank, result);
        }

        return NameUsageMatch.builder()
                .success(true)
                .scientificName(text(taxon, "scientificName"))
                .scientificNameAuthorship(text(taxon, "scientificNameAuthorship"))
                .taxonConceptID(text(taxon, "taxonID"))
                .rank(rank == null ? null : rank.toLowerCase(Locale.ROOT).replace('_', ' '))
                .rankID(rankID(rank))
                .matchType(matchType(result, q))
                .synonymType(synonym ? (status.equals("MISAPPLIED") ? status : "SYNONYM") : null)
                .kingdom(name(lineage, "KINGDOM")).kingdomID(id(lineage, "KINGDOM"))
                .phylum(name(lineage, "PHYLUM")).phylumID(id(lineage, "PHYLUM"))
                .classs(name(lineage, "CLASS")).classID(id(lineage, "CLASS"))
                .order(name(lineage, "ORDER")).orderID(id(lineage, "ORDER"))
                .family(name(lineage, "FAMILY")).familyID(id(lineage, "FAMILY"))
                .genus(name(lineage, "GENUS")).genusID(id(lineage, "GENUS"))
                .species(name(lineage, "SPECIES")).speciesID(id(lineage, "SPECIES"))
                .vernacularName(vernacularName(result))
                .speciesGroup(text(result, "taxonomicGroup") == null ? null
                        : Collections.singletonList(text(result, "taxonomicGroup")))
                .issues(Collections.singletonList(
                        "MISAPPLIED".equals(status) ? "misappliedName" : "noIssue"))
                .build();
    }

    /** GBIF does not report how it matched, so only exact matches can be inferred. */
    private static String matchType(JsonNode result, String q) {
        if (q == null) return null;
        String query = q.trim();
        if (query.equalsIgnoreCase(text(result, "scientificName"))) return "exactMatch";
        for (JsonNode vernacular : result.path("vernacularNames")) {
            if (query.equalsIgnoreCase(text(vernacular, "vernacularName"))) return "vernacularMatch";
        }
        return null;
    }

    /** GBIF only returns the vernacular names that matched the query. */
    private static String vernacularName(JsonNode result) {
        JsonNode names = result.path("vernacularNames");
        for (String language : LANGUAGES) {
            for (JsonNode name : names) {
                if (language.equals(text(name, "language"))) return text(name, "vernacularName");
            }
        }
        return text(names.path(0), "vernacularName");
    }

    private static Integer rankID(String rank) {
        if (rank == null) return null;
        switch (rank) {
            case "KINGDOM": return 1000;
            case "PHYLUM": return 2000;
            case "CLASS": return 3000;
            case "ORDER": return 4000;
            case "FAMILY": return 5000;
            case "GENUS": return 6000;
            case "SPECIES": return 7000;
            case "SUBSPECIES": return 8000;
            default: return null;
        }
    }

    private static String name(Map<String, JsonNode> lineage, String rank) {
        JsonNode usage = lineage.get(rank);
        return usage == null ? null : text(usage, "scientificName");
    }

    private static String id(Map<String, JsonNode> lineage, String rank) {
        JsonNode usage = lineage.get(rank);
        return usage == null ? null : text(usage, "taxonID");
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isValueNode() && !value.isNull() ? value.asText() : null;
    }

    /** Makes "ambiguous synonym" and "AMBIGUOUS_SYNONYM" compare equal. */
    private static String normalise(String value) {
        return value == null ? null : value.trim().toUpperCase(Locale.ROOT).replace(' ', '_');
    }
}
