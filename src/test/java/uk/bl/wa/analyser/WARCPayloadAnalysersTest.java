package uk.bl.wa.analyser;

import java.util.Map;
import java.util.Set;
import java.util.HashSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.archive.io.ArchiveRecordHeader;

/*
 * #%L
 * warc-indexer
 * %%
 * Copyright (C) 2013 - 2025 The webarchive-discovery project contributors
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 2 of the
 * License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-2.0.html>.
 * #L%
 */
import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;

import junit.framework.TestCase;
import uk.bl.wa.solr.SolrFields;
import uk.bl.wa.solr.SolrRecord;
import uk.bl.wa.solr.SolrRecordFactory;

public class WARCPayloadAnalysersTest extends TestCase {
    private static Logger log = LoggerFactory.getLogger(WARCPayloadAnalysersTest.class);

    public void testProcessContentType() {
        WARCPayloadAnalysers ana = getWARCPayloadAnalysers();

        // For ISSUE-289: https://github.com/ukwa/webarchive-discovery/issues/289
        // Set up a test with the Header/served content type, but the identified content type is 'application/octet-stream'
        ArchiveRecordHeader header = new FakeHeader("whatever/localrun-job87-20150219-133227.warc", "video/mp4");
        SolrRecord solr = SolrRecordFactory.createFactory(null).createRecord();
        solr.setField(SolrFields.SOLR_CONTENT_TYPE, "application/octet-stream");

        // Determine the full and normalised content types from there:
        ana.processContentType(solr, header, 1000, false);

        // If other format identification has failed, the served type should win:
        assertEquals("The final content type should fall back on the served content type", "video/mp4", solr.getFieldValue(SolrFields.FULL_CONTENT_TYPE));
        assertEquals("The final normalized content type should fall back on the served content type", "video", solr.getFieldValue(SolrFields.SOLR_NORMALISED_CONTENT_TYPE));
    }
    public void testNormalisedContentTypes() {
        WARCPayloadAnalysers ana = getWARCPayloadAnalysers();
        String[][] cases = {
                // content_type, expected content_type_norm, expected type
                {"text/css; charset=UTF-8",                    "css",        "Data"},
                {"application/javascript; charset=ISO-8859-1", "javascript", "Data"},
                {"text/javascript",                            "javascript", "Data"},
                {"application/x-javascript",                   "javascript", "Data"},
                {"application/json",                           "json",       "Data"},
                {"application/ld+json",                        "json",       "Data"},
                {"application/xml; version=1.0",               "xml",        "Data"},
                {"text/xml",                                   "xml",        "Data"},
                {"application/rss+xml",                        "xml",        "Data"},
                // Matched by earlier branches, must not become xml:
                {"application/xhtml+xml; charset=UTF-8",       "html",       "Web Page"},
                {"image/svg+xml",                              "image",      "Image"},
                // Unchanged:
                {"text/plain; charset=UTF-8",                  "text",       "Document"},
                {"application/jsonp",                          "other",      "Other"},
        };
        for (String[] c : cases) {
            SolrRecord solr = SolrRecordFactory.createFactory(null).createRecord();
            solr.setField(SolrFields.SOLR_CONTENT_TYPE, c[0]);
            ana.processContentType(solr, new FakeHeader("test.warc", null), 1000, false);
            assertEquals("content_type_norm for " + c[0], c[1], solr.getFieldValue(SolrFields.SOLR_NORMALISED_CONTENT_TYPE));
            assertEquals("type for " + c[0], c[2], solr.getFieldValue(SolrFields.SOLR_TYPE));
        }
    }

    public void testDroidVersusTika() {
        WARCPayloadAnalysers ana = getWARCPayloadAnalysers();
        String[][] cases = {
                // tika, droid, served, expected content_type_full, expected content_type_norm
                {"text/plain; charset=UTF-8",   "text/css",             "text/css; charset=utf-8",     "text/css; charset=UTF-8",       "css"},
                {"text/plain; charset=ISO-8859-1", "application/json",  "application/json",            "application/json; charset=ISO-8859-1", "json"},
                {"text/plain",                  "application/javascript", "application/x-javascript",  "application/javascript",        "javascript"},
                {"text/plain",                  "application/xml; version=1.0", "text/plain",          "application/xml; version=1.0",  "xml"},
                // DROID's heuristic signatures match HTML fragments that start with CSS/data: trust the server's HTML
                {"text/plain; charset=UTF-8",   "text/css",             "text/html; charset=UTF-8",    "text/html; charset=UTF-8",      "html"},
                {"text/plain",                  "application/json",     "text/html; charset=\"utf-8\"", "text/html; charset=utf-8",     "html"},
                // JavaScript often carries CSS/JSON in strings: if the server says JavaScript, it is JavaScript
                {"text/plain; charset=ISO-8859-1", "text/css",          "text/javascript; charset=utf-8", "application/javascript; charset=ISO-8859-1", "javascript"},
                {"text/plain",                  "application/json",     "application/x-javascript",    "application/javascript",        "javascript"},
                // ... but CSS served as JSON stays CSS
                {"text/plain",                  "text/css",             "application/json; charset=UTF-8", "text/css",                  "css"},
                // A DROID format name without MIME type is ignored
                {"text/plain",                  "AV1 Image File Format", "text/plain",                 "text/plain",                    "text"},
                // Tika's specific type wins when DROID and the server disagree
                {"text/html; charset=UTF-8",    "text/css",             "text/html",                   "text/html; charset=UTF-8",      "html"},
                {"application/javascript; charset=ISO-8859-1", "text/css", "application/javascript", "application/javascript; charset=ISO-8859-1", "javascript"},
                {"application/javascript",      "application/json",     "application/x-javascript",    "application/javascript",        "javascript"},
                {"image/jpeg",                  "text/css",             "image/jpeg",                  "image/jpeg",                    "image"},
                // DROID and the server agree on CSS/JSON/JavaScript: they win over Tika (e.g. Tika misled by a .js URL)
                {"application/javascript; charset=ISO-8859-1", "text/css", "text/css;charset=UTF-8",  "text/css; charset=ISO-8859-1",  "css"},
                {"application/javascript",      "application/json",     "application/json; charset=UTF-8", "application/json",          "json"},
                {"text/html",                   "application/javascript", "text/javascript; charset=utf-8", "application/javascript",   "javascript"},
                {"application/xml",             "application/json",     "application/ld+json",         "application/json",              "json"},
        };
        for (String[] c : cases) {
            SolrRecord solr = SolrRecordFactory.createFactory(null).createRecord();
            solr.setField(SolrFields.SOLR_CONTENT_TYPE, c[0]);
            solr.setField(SolrFields.CONTENT_TYPE_DROID, c[1]);
            solr.setField(SolrFields.CONTENT_TYPE_SERVED, c[2]);
            ana.processContentType(solr, new FakeHeader("test.warc", null), 1000, false);
            String what = "tika=" + c[0] + ", droid=" + c[1] + ", served=" + c[2];
            assertEquals("content_type_full for " + what, c[3], solr.getFieldValue(SolrFields.FULL_CONTENT_TYPE));
            assertEquals("content_type_norm for " + what, c[4], solr.getFieldValue(SolrFields.SOLR_NORMALISED_CONTENT_TYPE));
        }
    }

    private WARCPayloadAnalysers getWARCPayloadAnalysers() {
        Config conf = ConfigFactory.parseURL(
                Thread.currentThread().getContextClassLoader().getResource("reference.conf"));
        return new WARCPayloadAnalysers(conf);
    }

    private class FakeHeader implements ArchiveRecordHeader {
        private final String arcPath;
        private final String mimeType;
        public FakeHeader(String arcPath, String mimeType) {
            this.arcPath = arcPath;
            this.mimeType = mimeType;
        }

        @Override
        public String getDate() {
            return null;
        }

        @Override
        public long getLength() {
            return 0;
        }

        @Override
        public long getContentLength() {
            return 1000;
        }

        @Override
        public String getUrl() {
            return null;
        }

        @Override
        public String getMimetype() {
            return this.mimeType;
        }

        @Override
        public String getVersion() {
            return null;
        }

        @Override
        public long getOffset() {
            return 0;
        }

        @Override
        public Object getHeaderValue(String key) {
            return null;
        }

        @Override
        public Set<String> getHeaderFieldKeys() {
            return new HashSet<String>();
        }

        @Override
        public Map<String, Object> getHeaderFields() {
            return null;
        }

        @Override
        public String getReaderIdentifier() {
            return arcPath;
        }

        @Override
        public String getRecordIdentifier() {
            return null;
        }

        @Override
        public String getDigest() {
            return null;
        }

        @Override
        public int getContentBegin() {
            return 0;
        }
    }
}
