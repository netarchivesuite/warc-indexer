/**
 * 
 */
package uk.bl.wa.analyser;

import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.apache.tika.mime.MediaType;
import org.archive.io.ArchiveRecordHeader;

import com.typesafe.config.Config;

import uk.bl.wa.analyser.payload.AbstractPayloadAnalyser;
import uk.bl.wa.analyser.payload.TikaPayloadAnalyser;
import uk.bl.wa.indexer.HTTPHeader;
import uk.bl.wa.solr.SolrFields;
import uk.bl.wa.solr.SolrRecord;
import uk.bl.wa.util.Instrument;
import uk.bl.wa.util.Normalisation;


/**
 * 
 * This runs the payload through all the analysers that the ServiceLoader can
 * find.
 * 
 * It runs Tika first, to set up the MIME type, then runs the rest.
 * 
 * TODO Entropy, compressibility, fuzzy hashes, etc. ?
 * 
 * @author anj
 *
 */
public class WARCPayloadAnalysers {
    private static Logger log = LoggerFactory.getLogger(WARCPayloadAnalysers.class );
    
    List<AbstractPayloadAnalyser> providers;

    TikaPayloadAnalyser tika = new TikaPayloadAnalyser();

    public WARCPayloadAnalysers(Config conf) {
        // Setup tika:
        tika.configure(conf);
        // And the rest:
        providers = AbstractPayloadAnalyser.getPayloadAnalysers(conf);
    }

    /**
     * @param source
     * @param header
     * @param httpHeader
     * @param tikainput
     * @param solr
     * @param content_length
     */
    public void analyse(String source, ArchiveRecordHeader header, HTTPHeader httpHeader, InputStream tikainput, SolrRecord solr, long content_length) {
        // Note: The repeated use of InputStreamUtils.maybeDecompress might cause multiple uncompressions.
        // This is acceptable as it saves memory/temporary disk space and because the compression schemes
        // used are GZip & Brotly, both of which are fairly light weight to decompress.
        final String url = Normalisation.sanitiseWARCHeaderValue(header.getUrl());
        log.debug("Analysing " + url);

        final long start = System.nanoTime();

        // Always run Tika first:
        // (this ensures the SOLR_CONTENT_TYPE is set)
        try {            
            tika.analyse(source, header, httpHeader, tikainput, solr);
            }
        catch (Exception e) {
            log.error("IOException analyzing content of '" + source + "' with tika", e);
        }

        // Now run the others:
        for (AbstractPayloadAnalyser provider : providers) {
            String mimeType = (String) solr.getField(SolrFields.SOLR_CONTENT_TYPE).getValue();
            if (provider.shouldProcess(mimeType)) {
                try {
                    // Reset input stream before running each parser:
                    tikainput.reset();
                    // Run the parser:
                    provider.analyse(source, header,httpHeader, tikainput, solr);
                } catch (Exception i) {
                    log.error(i + ": " + i.getMessage() + ";x; " + url + "@"
                            + header.getOffset(), i);
                }
            }
        }

        // Derive normalised/simplified content type:
        processContentType(solr, header, content_length, false);

        // End
        Instrument.timeRel("WARCIndexer.extract#analyzetikainput",
                "WARCPayloadAnalyzers.analyze#total", start);

    }

    /** Types that DROID-light finds with heuristic text signatures (not PRONOM's own). */
    private static final Set<MediaType> HEURISTIC_DROID_TYPES = Set.of(
            MediaType.text("css"), MediaType.application("json"), MediaType.application("javascript"));

    /** JavaScript MIME types used by servers, all meaning the same as application/javascript. */
    private static final Set<String> JAVASCRIPT_TYPES = Set.of(
            "application/javascript", "text/javascript", "application/x-javascript",
            "application/ecmascript", "text/ecmascript");

    /**
     * @return true if the served Content-Type is the same CSS, JSON or JavaScript type as DROID's, allowing for the
     *         usual aliases (e.g. text/javascript) and +json types (e.g. application/ld+json).
     */
    static boolean sameHeuristicType(MediaType droid, String served) {
        if (served == null) {
            return false;
        }
        String s = served.trim().toLowerCase(Locale.ROOT).replaceAll("\\s*;.*$", "");
        switch (droid.getBaseType().toString()) {
            case "text/css":
                return s.equals("text/css");
            case "application/json":
                return s.equals("application/json") || s.equals("text/json") || (s.startsWith("application/") && s.endsWith("+json"));
            case "application/javascript":
                return JAVASCRIPT_TYPES.contains(s);
            default:
                return false;
        }
    }

    /**
     * 
     * @param solr
     * @param header
     * @param content_length
     * @param revisit
     */
    void processContentType(SolrRecord solr, ArchiveRecordHeader header,long content_length, boolean revisit) {
        // Get the current content-type:
        String contentType = (String) solr
                .getFieldValue(SolrFields.SOLR_CONTENT_TYPE);

        // Store the raw content type from Tika:
        solr.setField(SolrFields.CONTENT_TYPE_TIKA, contentType);

        // Also get the other content types:
        MediaType mt_tika = MediaType.parse(contentType);
        if (solr.getField(SolrFields.CONTENT_TYPE_DROID) != null) {            
            MediaType mt_droid = MediaType.parse((String) solr.getField(SolrFields.CONTENT_TYPE_DROID).getFirstValue());
            // mt_droid is null when content_type_droid holds a format name (no MIME type in PRONOM)
            if (mt_droid != null && (mt_tika == null || mt_tika.equals(MediaType.OCTET_STREAM))) {
                contentType = mt_droid.toString();
            } else if (mt_droid != null && mt_tika != null && mt_tika.getBaseType().equals(MediaType.TEXT_PLAIN)) {
                // Tika only knows that it is text, DROID is more specific. But DROID's heuristic CSS/JSON/JavaScript
                // signatures also match HTML fragments that start with CSS or data and have no <html> tag.
                // If the server says HTML for those, the server is right.
                String served = (String) solr.getFieldValue(SolrFields.CONTENT_TYPE_SERVED);
                if (HEURISTIC_DROID_TYPES.contains(mt_droid.getBaseType())
                        && served != null && served.trim().toLowerCase(Locale.ROOT).startsWith("text/html")) {
                    MediaType mt_served = MediaType.parse(served.trim());
                    contentType = mt_served != null ? mt_served.toString() : "text/html";
                } else if ((mt_droid.getBaseType().equals(MediaType.text("css")) || mt_droid.getBaseType().equals(MediaType.application("json")))
                        && sameHeuristicType(MediaType.application("javascript"), served)) {
                    // JavaScript often carries CSS or JSON inside strings (e.g. MediaWiki's mw.loader.implement),
                    // so if the server says JavaScript, it is JavaScript
                    String charset = mt_tika.getParameters().get("charset");
                    MediaType js = MediaType.application("javascript");
                    contentType = (charset == null ? js : new MediaType(js, "charset", charset)).toString();
                } else {
                    // Keep Tika's charset, if any
                    String charset = mt_tika.getParameters().get("charset");
                    contentType = (charset == null ? mt_droid : new MediaType(mt_droid, "charset", charset)).toString();
                }
            } else if (mt_droid != null && mt_tika != null && HEURISTIC_DROID_TYPES.contains(mt_droid.getBaseType())
                    && sameHeuristicType(mt_droid, (String) solr.getFieldValue(SolrFields.CONTENT_TYPE_SERVED))) {
                // DROID and the server agree on CSS/JSON/JavaScript: that wins over Tika, which can be misled by the URL
                String charset = mt_tika.getParameters().get("charset");
                contentType = (charset == null ? mt_droid : new MediaType(mt_droid, "charset", charset)).toString();
            } else if (mt_droid != null && mt_tika != null && mt_droid.getBaseType().equals(mt_tika.getBaseType()) && mt_droid.getParameters().get("version") != null) {
                // Union of results:
                mt_tika = new MediaType(mt_tika, mt_droid.getParameters());
                contentType = mt_tika.toString();
            }
            
        }

        // Allow header MIME
        if (contentType != null && (contentType.isEmpty() || "application/octet-stream".equals(contentType))) {
            if (header.getHeaderFieldKeys()
                    .contains("WARC-Identified-Payload-Type")) {
                contentType = ((String) header.getHeaderFields()
                        .get("WARC-Identified-Payload-Type"));
            } else if (solr.containsKey(SolrFields.CONTENT_TYPE_SERVED)) {
                contentType = (String)solr.getFieldValue(SolrFields.CONTENT_TYPE_SERVED);
            } else {
                contentType = header.getMimetype();
            }
        }
        // Determine content type:
        if (contentType != null)
            solr.setField(SolrFields.FULL_CONTENT_TYPE, contentType);

        // If zero-length, then change to application/x-empty for the
        // 'content_type' field.
        if (content_length == 0 && !revisit)
            contentType = "application/x-empty";

        // Content-Type can still be null
        if (contentType != null) {
            // Strip parameters out of main type field:
            solr.setField(SolrFields.SOLR_CONTENT_TYPE,
                    contentType.replaceAll(";.*$", ""));

            if (contentType.matches("^image/.*$")) {
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "image");
                solr.setField(SolrFields.SOLR_TYPE, "Image");
            } else if (contentType.matches("^audio/.*$")
                    || contentType.matches("^application/vnd.rn-realaudio$")) {
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "audio");
                solr.setField(SolrFields.SOLR_TYPE, "Audio");
            } else if (contentType.matches("^video/.*$")
                    || contentType.matches("^application/mp4$")
                    || contentType.matches("^application/vnd.rn-realmedia$")) {
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "video");
                solr.setField(SolrFields.SOLR_TYPE, "Video");
            } else if (contentType.matches("^text/htm.*$")
                    || contentType.matches("^application/xhtml.*$")) {
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "html");
                solr.setField(SolrFields.SOLR_TYPE, "Web Page");
            } else if (contentType.matches("^application/pdf.*$") || contentType.matches("^application/illustrator.*$")) {  // NEW: PDF-compatible Illustrator files
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "pdf");
                solr.setField(SolrFields.SOLR_TYPE, "Document");
            } else if (contentType.matches("^.*word$")
                    || contentType.matches("^.*wordprocessingml.*$")          // NEW: .docx, .dotx (OOXML)
                    || contentType.matches("^application/vnd.ms-word\\..*macroenabled.*$")) { // NEW: .docm
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "word");
                solr.setField(SolrFields.SOLR_TYPE, "Document");
            } else if (contentType.matches("^.*excel$")
                    || contentType.matches("^.*spreadsheetml.*$")             // NEW: .xlsx, .xltx (OOXML)
                    || contentType.matches("^application/vnd.ms-excel\\..*macroenabled.*$")) { // NEW: .xlsm
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "excel");
                solr.setField(SolrFields.SOLR_TYPE, "Data");
            } else if (contentType.matches("^.*powerpoint$")
                    || contentType.matches("^.*presentationml.*$")            // NEW: .pptx, .potx, .ppsx (OOXML)
                    || contentType.matches("^application/vnd.ms-powerpoint\\..*macroenabled.*$")) { // NEW: .pptm
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "powerpoint");
                solr.setField(SolrFields.SOLR_TYPE, "Presentation");
            } else if (contentType.matches("^text/css(;.*)?$")) {
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "css");
                solr.setField(SolrFields.SOLR_TYPE, "Data");
            } else if (contentType.matches("^(application|text)/(x-)?(javascript|ecmascript)(;.*)?$")) {
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "javascript");
                solr.setField(SolrFields.SOLR_TYPE, "Data");
            } else if (contentType.matches("^(application|text)/([^;]+\\+)?json(;.*)?$")) { // also e.g. ld+json, manifest+json
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "json");
                solr.setField(SolrFields.SOLR_TYPE, "Data");
            } else if (contentType.matches("^(application|text)/([^;]+\\+)?xml(;.*)?$")) { // also e.g. rss+xml, atom+xml. XHTML and SVG are matched above
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "xml");
                solr.setField(SolrFields.SOLR_TYPE, "Data");
            } else if (contentType.matches("^text/plain.*$")) {
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "text");
                solr.setField(SolrFields.SOLR_TYPE, "Document");
            } else {
                solr.setField(SolrFields.SOLR_NORMALISED_CONTENT_TYPE, "other");
                solr.setField(SolrFields.SOLR_TYPE, "Other");
            }

            // Remove text from JavaScript, CSS, ...
            if (contentType.startsWith("application/javascript")
                    || contentType.startsWith("text/javascript")
                    || contentType.startsWith("text/css")) {
                solr.removeField(SolrFields.SOLR_EXTRACTED_TEXT);
            }
        }
    }

}
