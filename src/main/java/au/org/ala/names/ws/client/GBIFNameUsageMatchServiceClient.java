package au.org.ala.names.ws.client;

import au.org.ala.names.ws.api.NameMatchService;
import au.org.ala.names.ws.api.NameSearch;
import au.org.ala.names.ws.api.NameUsageMatch;
import au.org.ala.ws.ClientConfiguration;
import au.org.ala.ws.ClientException;
import okhttp3.OkHttpClient;
import org.cache2k.Cache;
import retrofit2.Call;
import retrofit2.HttpException;
import retrofit2.Response;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GBIFNameUsageMatchServiceClient implements NameMatchService {
    private static final Logger log = LoggerFactory.getLogger(GBIFNameUsageMatchServiceClient.class);

    private final GBIFTaxonSearchClient gbifTaxonSearchClient;
    private final OkHttpClient okHttpClient;
    // A data cache, if configured
    private final Optional<Cache<NameSearch, MatchResult>> matchCache;

    /**
     * Creates an instance using the provided configuration settings.
     *
     * @param configuration Rest client configuration
     * @throws IOException if unable to build underlying services
     */
    public GBIFNameUsageMatchServiceClient(ClientConfiguration configuration, String baseUrl, String datasetKey) throws IOException {
        this.okHttpClient = configuration.createClient();
        this.matchCache = configuration.buildDataCache(NameSearch.class, MatchResult.class)
                .map(b -> b.loader(k -> MatchResult.empty(k)).build());
        this.gbifTaxonSearchClient = new GBIFTaxonSearchClient(this.okHttpClient, baseUrl, datasetKey);
    }

    /**
     * Search for a match for a search key.
     *
     * @param search The search key
     * @return The matching result
     * @see NameMatchService#match(NameSearch)
      */
    @Override
    public NameUsageMatch match(NameSearch search) {
        log.warn("match search: {}", search);
        if (!this.matchCache.isPresent()) {
            NameUsageMatch match = NameUsageMatch.builder().success(false).build();
            if (search.getScientificName() != null) {
                match = this.gbifTaxonSearchClient.searchScientificName(search.getScientificName());
            } else if (search.getVernacularName() != null) {
                match = this.gbifTaxonSearchClient.searchVernacularName(search.getVernacularName());
            }
            log.warn("no cache match: {}", match);
            return match;
        }
        MatchResult result = this.matchCache.get().get(search);
        NameUsageMatch match = this.resolve(result);
        log.warn("cache match: {}", match);
        return match;
    }

    // Resolve a result and return the match
    protected NameUsageMatch resolve(MatchResult result) {
        if (result.getValue() == null) {
            NameSearch search = result.getKey();
            NameUsageMatch match = NameUsageMatch.builder().success(false).build();
            if (search.getScientificName() != null) {
                match = this.gbifTaxonSearchClient.searchScientificName(search.getScientificName());
            } else if (search.getVernacularName() != null) {
                match = this.gbifTaxonSearchClient.searchVernacularName(search.getVernacularName());
            }
            result.setValue(match);
            this.matchCache.get().put(result.getKey(), result);
        }
        return result.getValue();
    }

    /**
     * Search for a match for a list of search keys.
     *
     * @param searches The search keys
     * @return The matching results
     * @see NameMatchService#matchAll(List)
     */
    @Override
    public List<NameUsageMatch> matchAll(List<NameSearch> searches)  {
        log.warn("matchAll searches: {}", searches);
        return searches.stream().map(this::match).collect(Collectors.toList());
    }

    /**
     * Find a mataching taxon based on the Linnaean hierarchy.
     *
     * @param scientificName       The scientific name
     * @param kingdom              The Linnaean kingdom name
     * @param phylum               The Linnaean phylum name
     * @param clazz                The Linnaean class name
     * @param order                The Linnaean order name
     * @param family               The Linnaean family name
     * @param genus                The Linnaean genus name
     * @param specificEpithet      The specific epithet (species component of a binomial name)
     * @param infraspecificEpithet The infraspecific epithet (subspecies, variety etc component of a trinomial name)
     * @param rank                 The Linnaean rank name
     * @return A matching taxon, with success=false if not found
     * @see #match(NameSearch)
     */
    @Override
    public NameUsageMatch match(String scientificName, String kingdom, String phylum, String clazz, String order, String family, String genus, String specificEpithet, String infraspecificEpithet, String rank) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Search for a taxon with a given scientific name.
     * <p>
     * This method is vulnerable to ambiguity issues, such as homonyms
     * or pro-parte synonyms.
     * </p>
     *
     * @param scientificName The scientific name of the taxon
     * @return A matching taxon, with success=false if not found
     */
    @Override
    public NameUsageMatch match(String scientificName) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Search for a taxon with a given vernacular (common) name.
     * <p>
     * Vernacular names do not reliably map onto individual taxa.
     * A "best-effort" result is returned.
     * </p>
     *
     * @param vernacularName The vernacular name to search for
     * @return A matching taxon, with success=false if not found
     */
    @Override
    public NameUsageMatch matchVernacular(String vernacularName) {
        log.warn("matchVernacular vernacularName: {}", vernacularName);
        NameUsageMatch match = this.gbifTaxonSearchClient.searchVernacularName(vernacularName);
        log.warn("match: {}", match);
        return match;
    }

    /**
     * Set a set of valid names for a specific rank.
     * <p>
     * This is really only intended for hihger ranks, such as kingdom.
     * If an empty set is returned, then it should be assumed that any name is valid.
     * </p>
     *
     * @param rank The rank
     * @return The list of valid names, empty for any
     */
    @Override
    public Boolean check(String name, String rank) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Autocomplete search
     *
     * @param query             The beginning of the names to match (scientific or vernacular)
     * @param max               The maximum number of matches to return
     * @param includeSynonyms   Include synonym matches
     * @return  The list of autocomplete matches.
     */
    @Override
    public List<Map> autocomplete(String query, Integer max, Boolean includeSynonyms) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Search for a record with a specific LSID.
     *
     * @param id      The taxon identifier
     * @return The matching LSID or null.
     */
    @Override
    public String searchForLsidById(String id) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Search for an LSID with a scientific name.
     *
     * @param name      The scientific name.
     * @return The matching LSID or null.
     */
    @Override
    public String searchForLSID(String name) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Search for a list of LSIDs with a list of scientificName or scientificName(kingdom).
     *
     * @param taxaQueries      The scientificName or scientificName(kingdom).
     * @return The list of matches. Each match is the LSID or null.
     */
    @Override
    public List<String> getGuidsForTaxa(List<String> taxaQueries) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Search for a list of vernacular names for an LSID.
     *
     * @param lsid      The taxon identifier
     * @param max       The maximum number of vernaculars to return
     * @return The list of matches. Each match is the LSID or null.
     */
    @Override
    public Set<String> getCommonNamesForLSID(String lsid, Integer max) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Get taxon information via a specific taxon identifier.
     *
     * @param taxonID The taxon identifier
     * @return A matching taxon, with success=false if not found
     */
    @Override
    public NameUsageMatch get(String taxonID, Boolean follow) {
        log.warn("get taxonId: {}", taxonID);
        NameUsageMatch match = this.gbifTaxonSearchClient.searchTaxonID(taxonID);
        log.warn("match: {}", match);
        return match;
    }

    /**
     * Bulk lookup of taxon information for a list of taxon identifiers.
     *
     * @param taxonIDs The list of taxon identifiers
     * @param follow Follow synonyms to the accepted taxon
     *
     * @return The list of matches, will fail results for no match.
     */
    @Override
    public List<NameUsageMatch> getAll(List<String> taxonIDs, Boolean follow) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Get the scientific name for a specific taxon identifier.
     *
     * @param taxonID The taxon identifier
     * @param follow  Follow syonynms to return the accepted taxon
     * @return The matching name, or null for not found
     */
    @Override
    public String getName(String taxonID, Boolean follow) {
        throw new UnsupportedOperationException("not implemented");
    }

    /**
     * Bulk lookup of scientific names for taxon identifiers.
     *
     * @param taxonIDs The taxon identifiers
     * @param follow   Follow syonynms to return the accepted taxon
     * @return A list containing the matching name The matching taxon, or null for not found
     */
    @Override
    public List<String> getAllNames(List<String> taxonIDs, Boolean follow) {
        throw new UnsupportedOperationException("not implemented");
    }

    @Override
    public void close() throws IOException {
        if (Objects.nonNull(okHttpClient) && Objects.nonNull(okHttpClient.cache())) {
            File cacheDirectory = okHttpClient.cache().directory();
            if (cacheDirectory.exists()) {
                try (Stream<File> files = Files.walk(cacheDirectory.toPath())
                        .sorted(Comparator.reverseOrder())
                        .map(Path::toFile)) {
                    files.forEach(File::delete);
                }
            }
        }
    }
}
