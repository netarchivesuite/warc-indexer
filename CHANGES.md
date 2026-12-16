**NOTE** Generally, we only add terms to the Solr schema, so it should usually be compatible with previous versions (i.e. clients should be able to query across both without modification). However, there are been a small number of fixes which unfortunately required breaking changes you may need to be aware of or work-around. e.g. [hash becomes single-valued](https://github.com/ukwa/webarchive-discovery/issues/95) from 3.0.0 to 3.1.0

Unreleased


3.5.3
-----

### Performance

- **DROID-light no longer allocates 20 MB per record.** The buffer now starts at 64 KB and grows as needed up to the same 20 MB limit, so payloads of 20 MB
  or more are handled exactly as before. Indexed output is unchanged. Measured on two real WARCs (850 MB in total,
  5 runs per version): median wall time down 5.6% and CPU time down 6.3%. GC pauses fell from 3,032 to 1,405, and pauses caused by humongous allocations from 3,015 to 10.
  
- **DROID-light Further Speed up detection ~4x and raise anchor window to 150,000.**
- Upgraded signature file from v124 to v125. Added draft signature spec detection for JSON/CSS/Javascript.
- Try each signature's cheapest byte sequence first
- Index signatures by first byte of the file (skips ~65% per file)
- Search plain byte[] when the whole file is in memory
- Start anchor search at SubSeqMinOffset instead of offset 0
- MAX_ANCHOR_SEARCH_DISTANCE 35,000 -> 150,000 (covers all 272 corpus
  files that need a large window); cost is now independent of window
- Add SearchShortcutsTest; update README/SIGNATURE_DESIGN
  

### Content types: new `content_type_norm` values

- **Four new values in `content_type_norm`:** `css`, `javascript`, `json` and `xml` (also RSS, Atom and other
  `+xml` types). The `type` field is `Data` for all four. Until now these records were `other`/`Other`, or
  `text`/`Document` when Tika only found plain text. Existing indexes keep the old values until they are
  re-indexed. As before, the extracted text of CSS and JavaScript is not indexed.
- **DROID now overrules Tika in two more cases:** when Tika only detects `text/plain` (as it already did for
  `application/octet-stream`), and for CSS, JSON and JavaScript when DROID and the server's `Content-Type` agree.
  If the server says HTML or JavaScript where DROID found CSS or JSON, the server's type is kept, because those
  pages often contain CSS or JSON inside them.

### OCR disabled

- **Tika no longer runs OCR.** Until now, Tika ran OCR on images and PDFs whenever the `tesseract` binary was
  installed on the indexing machine, so the extracted text depended on that machine. OCR is now always off. If you
  indexed with tesseract installed, images will no longer get OCR text in `content`.

### Output regression tests

- **Golden-file test added.** `WARCIndexerGoldenFileTest` indexes the test archives in `src/test/resources` and
  compares every resulting document, field by field, with expected output committed under
  `src/test/resources/golden/`. Any change to what the indexer produces now fails the build until the expected files
  are regenerated, so the change shows up as a readable diff in the pull request. When a change is intended,
  regenerate the files with `mvn test -Dtest=WARCIndexerGoldenFileTest -Dupdate.golden=true` and commit them with
  the change. Image analysis is off in the default configuration, so image fields (PDQ, pHash) are not covered yet.

### Fixes

- **Files sent with `Content-Encoding: x-gzip` are now decompressed.** Old Apache servers sent compressed files
  such as `.pdf.gz` and `.ps.gz` this way. These records are now identified as the file inside (PDF, PostScript, ...)
  and its text is extracted into `content`. Before, they were indexed as gzip files with no extracted text.
- **Truncated or corrupt gzip content no longer fails the record.** The part that can be decompressed is identified
  and its text extracted. This is common in old crawls with a size limit per record.



### Language detection: replaced CarrotSearch langid-java with Apache Tika (OpenNLP)

CarrotSearch's `langid-java` is archived/unmaintained upstream. Language detection now uses Apache Tika's OpenNLP-based detector (`tika-langdetect-opennlp`), supporting 103 languages (per Tika's own documentation).

- Norwegian is no longer lumped together as a single `no`: the detector distinguishes Norwegian Bokmål (`nb`) from Norwegian Nynorsk (`nn`) and indexes them separately.
- `content_language` keeps using the same two-letter ISO 639-1 codes as before (except for Norwegian) -- the detector's native ISO 639-3 (three-letter) codes are mapped back to their ISO 639-1 equivalent where one exists, so existing queries/facets are unaffected.
- Language detection is now skipped for record types that aren't natural-language prose, checked via MIME type and, as a fallback, file extension:
  - Mimetypes skipped: `text/css`, `application/javascript`, `text/javascript`, `application/x-javascript`, `application/ecmascript`, `text/ecmascript`, `application/json`, `text/json`, `application/ld+json`, `application/manifest+json`, `application/feed+json`, `application/rss+xml`, `application/atom+xml`, `application/xml`, `text/xml`, `application/xml-dtd`, `image/svg+xml`, `text/csv`, `text/tab-separated-values`, `application/x-yaml`, `text/yaml`, `text/x-yaml`, `text/calendar`, `text/vcard`, `text/x-vcard`, `application/x-sh`, `text/x-shellscript`, `application/sql`, `text/x-sql`, `application/x-httpd-php`, `text/x-php`, `text/x-python`, `text/x-java-source`, `text/x-csrc`, `text/x-c++src`.
  - `content_type_ext` (file extension) skipped as a fallback, for files served with a generic mimetype such as `text/plain`: `ftl`, `properties`, `po`, `pot`, `mo`, `strings`, `resx`, `xlf`, `xliff`, `lang`, `ini`, `cfg`, `toml`, `env`, `lock`, `yml`, `yaml`, `css`, `js`, `json`, `xml`, `svg`, `csv`, `tsv`, `sql`, `sh`.
- The `langdetectprofiles` config option -- used under `langid-java` to select and order which languages were tested, e.g. for performance or to limit detection to languages relevant to a collection -- has been removed from the shipped `.conf` files. Tika's OpenNLP detector always scores against its full, fixed language model and has no supported way to restrict or prioritise a subset, so this setting is no longer read anywhere and has no effect if present in a custom config.

### Dependency cleanup and upgrades

This part of the release cleans up and upgrades the Maven dependencies and fixes several version
conflicts in the shaded jar (`jar-with-dependencies`). Some of these conflicts could cause runtime failures.

The code is compiled for Java 11, so Java 11 is the minimum, not a requirement. It runs on Java 11, 17 and 21.
Java 25 is not supported, because Solr 9 does not run on it.

- **Solr, Lucene and OpenSearch aligned.**
  - The jar contained a mix of Lucene versions: `lucene-core` 8.11.4 (pinned by `tika-bom`), modules at 9.11.1
    (Solr 9.8.1's version) and modules at 9.12.1 (OpenSearch 2.19.2's version).
  - Solr is upgraded from 9.8.1 to **9.10.1**, and all Lucene modules are pinned to **9.12.3** through a single
    `lucene.version` property. Solr 9.10 and OpenSearch 2.19.2 both build on the Lucene 9.12 line, so one Lucene
    version now serves both. Staying on Solr 9.8.1 was not possible: it does not run on Lucene 9.12 (the
    `Lucene99Codec` class moved).
  - SolrJ 9.x needs Jetty 10, but `tika-bom` pinned Jetty 9.4.57. This would most likely have broken the
    ZooKeeper/SolrCloud mode (`--solr-zookeepers`). Jetty is now 10.0.26 through `jetty-bom`, imported before
    `tika-bom`. ZooKeeper is 3.9.4, matching Solr 9.10.
  - `jakarta.annotation-api` is pinned to 2.1.1. OpenSearch brought in 1.3.5, which breaks Solr 9's Jersey 3.
  - `ClientUtils.toXML` was removed in SolrJ 9.10. `SolrRecord.toXml()` now produces the same XML through
    `ClientUtils.writeXML`.
  - The OpenSearch client stays at 2.19.2. No downgrade was needed.
- **The embedded Solr unit test works again.** `WARCIndexerEmbeddedSolrTest` had been disabled (`@Ignore`) for
  years. It now starts an embedded Solr 9.10 with the `solr9` configuration and passes in both Maven and the IDE.
- **Other version conflicts fixed:** PDFBox (2.0.32 / 2.0.34 mixed), BouncyCastle (an old 1.65 duplicating 1.80),
  ZooKeeper, TwelveMonkeys, and duplicate `javax.activation` and `javax.xml` classes (`xml-apis`).
- **Logging:** SLF4J upgraded to 2.0.17 with `log4j-slf4j2-impl`, the versions Tika and SolrJ are built against.
- **Dependencies removed:**
  - `itextpdf`: unused, and AGPL-licensed, which conflicts with this project's GPLv2.
  - `servlet-api`.
  - Our own direct `xercesImpl` dependency, a workaround from 2014. Tika still brings in Xerces itself.
  - The native `netty-tcnative-boringssl-static` binaries for all platforms.
- **Code no longer uses Joda-Time or commons-lang 2.x:** it now uses `java.time` and `commons-lang3`. Libraries
  the code uses directly are now declared in the pom instead of arriving through other dependencies.
- **Build:** Maven plugins upgraded, the enforcer plugin added (Java 11+, Maven 3.6.3+), and
  `dependency-reduced-pom.xml` is no longer written to the project root.
- **Images:** ICO images (favicons) can now be read, so they get width and height. The warning
  "Image could not be read" is now only logged when an image really cannot be parsed, not for images skipped
  because they are too small or too large. Timing for the PDQ and pHash calculations has been added to the
  performance statistics.

### Fixes

- **Better cleanup of temporary cache files.** Payloads cached on disk (records larger than `inMemoryThreshold`)
  and Tika's temporary files are now always deleted after each record, also for revisit records, records where
  parsing fails or throws an exception, and MIME types excluded from parsing. Before, these could be left in the
  temp directory until the indexing job ended, using disk space and open file handles on large indexing runs.

3.5.2
-----
Minimum default image height/width changed from 150 pixels to 100 pixels for PDQ-hash (image similarity). This can still produce good matches.
Added support for image format WebP required for calculating PDQ-Hash/pHash (com.twelvemonkeys.imageio dependency)


3.5.1
-----

### Replaced DROID/nanite with a custom re-implementation (`droid-light`)

The previous DROID/nanite-based format identification could hang indefinitely on certain files — a combinatorial explosion in one specific signature's fragment-matching logic (triggered by, among others, some MP3 files) could stall indexing entirely, with no timeout or recovery. `droid-light` is a from-scratch re-implementation of DROID's binary signature matching, built and extensively tested against real archived content, with this failure mode structurally eliminated — matching is now bounded and predictable regardless of file content.

Signature file upgraded to `DROID_SignatureFile_V124.xml` (from the previous, older version).

Performance is broadly comparable to the previous implementation — some formats (e.g. MP4) are measurably faster; most are roughly on par. A new fast-path mode also allows checking against just the small set of signatures relevant to a file's declared HTTP `Content-Type`, when available, before falling back to a full scan.

- **Memory safety**: large files are read via bounded head+tail windows rather than being loaded in full, so memory usage stays predictable regardless of file size.
- **Known limitation, not a regression**: formats with no binary signature in PRONOM (e.g. CSS, JavaScript, plain text) were never identifiable by DROID either, old or new — `content_type_droid` will not report these regardless of implementation.
- **Local signature additions**: two signature entries have been added locally, beyond the stock V124 release — one for an EOT font version not covered by PRONOM, one for SVG files without an XML declaration.

-  **Memory safety**: The reading image/height of an image without loading the whole image into memory. This will fix some out of memory errors.


3.5.0
-----

### Features

- **Java 11:** Minimum Java version upgraded from 8 to 11.

### Configuration

- `config3.xml` bumped to version 3.5.

- **Perceptual image hashing (PDQ and pHash):** Images are now indexed with two perceptual hash
  algorithms for near-duplicate image detection at scale. PDQ hash (256-bit) is Meta's algorithm,
  well-suited for billion-scale similarity search. pHash (64-bit) is a classic DCT-based perceptual
  hash. Both are computed from the decoded `BufferedImage` in a single pipeline pass alongside the
  existing dimension extraction. Images smaller than 150px in either dimension are skipped.

- **New config property `warc.index.extract.content.images.calculateHashes`:** Controls whether
  perceptual hashes are computed during indexing. **Enabled by default.** Users indexing into an
  existing Solr schema that does not include the new hash fields must explicitly disable this
  property to avoid indexing errors: warc.index.extract.content.images.calculateHashes = false

- **New Solr fields for perceptual hashes:** Nine hash fields are added to the schema:
  image_pdq_hash (original orientation) plus seven dihedral variants
  (image_pdq_rotate90_hash, image_pdq_rotate180_hash, image_pdq_rotate270_hash,
  image_pdq_flipX_hash, image_pdq_flipY_hash, image_pdq_flipPlus1_hash,
  image_pdq_flipMinus1_hash) and image_p_hash. Dynamic field patterns for LSH banding are
  also added: 8 bands per PDQ dihedral variant (image_pdq_*_band_*) and 2 bands for pHash
  (image_p_hash_band_*), enabling efficient approximate similarity search without scanning the
  full index. Band fields are indexed but not stored, as they are used only for lookup and not
  needed in search results.
  
- **External service enrichment:** Solr documents can now be enriched by calling an external
  HTTP service during indexing. The service is called once per WARC record and the response is
  mapped back into Solr fields. Request and response mappings are fully configurable, keeping
  the integration independent of specific Solr field names. See the `enrich` property in
  `config3.xml` for configuration details. Implementation is in `ExternalServiceSolrFieldEnricher`.

- **New config property `warc.enrich.enabled`:** Controls whether external service enrichment
  is active during indexing. **Disabled by default.** Enable this property and configure the
  `enrich` section in `config3.xml` to use the external enrichment service.

- **New Solr fields for content safety via warc-safe integration:** Four new fields support
  integration with the [warc-safe](https://github.com/natliblux/warc-safe) content safety service:
  `nfw_probability`, `is_nsfw`, `is_virus` and `virus_description`. These are populated via the
  external service enrichment mechanism described above.



3.4.0
-----
* No breaking changes in the 3.4.0 release. Several rare crash bugs has been fixes so whole ARC/WARC-file will be indexed. New packaging.<br>
  Many of rare ARC/WARC parsing errors has also been fixed in JWARC (https://github.com/iipc/jwarc) when indexing to Outback CDX server.
* Warc-indexer repository moved from https://github.com/ukwa/webarchive-discovery/ to https://github.com/netarchivesuite/warc-indexer
* The warc-indexer is now a single stand alone maven module extracted from the /webarchive-discovery/ project. All commit history has been preserved.<br>
  And the uber-jar has shrunk from 175MB to 137MB. Thanks to @Asger-KB (Asger) for the PR:  https://github.com/netarchivesuite/warc-indexer/pull/3<br>
  Upgrade third party dependencies and complete rewrite of the maven packing shading into uber-jar. This removed several duplicate dependencies clashes. <br>
  Thanks @Asger-KB (Asger) for the new maven package build.
* Remove default value for disable-commit. Closing https://github.com/ukwa/webarchive-discovery/issues/319
 Thanks to @bnfleb (Leslie) for this fix.
* Remove port number from url_norm. Closing: https://github.com/ukwa/webarchive-discovery/issues/284
* Fixed (regression error?) that sometimes words where concatenated without white space from tika analysis.
* Fixed PDF text extraction. Often (~5% of PDF's) no text was extracted and document had content_text_length:0 . <br>
  Thanks @Asger-KB (Asger) for help with the tricky debugging required to find and fix it in PR: https://github.com/netarchivesuite/warc-indexer/pull/5
* Minor change in top private domain calculation (domain field) due to com.google.guava upgrade. 
  For example is foo.blogspot.dk no longer top private domain while foo.blogspot.com still is. <br>
  See: https://github.com/google/guava/wiki/InternetDomainNameExplained for more details.<br>
  The host field is unchanged.
* Fixed regression error. Image links > 2048 characters are ignored and will not give solr indexing error.  This was often data: base64 character encoded images or invalid html.
* Fix invalid http status code in old ARC files. The value "200Ok" was used by some webservers. Error in parsing status to an integer will default to http status 200. The bug stopped indexing of that ARC file so all subsequent records was not indexed.  Closing https://github.com/netarchivesuite/warc-indexer/issues/8
* Redirect URLS in solr field 'redirect_to_norm' now limited to 2048 characters. Some crawler traps produced urls > 32K characters.
* Skip parsing href links > 2048 characters. Also check host length <256 characters before parsing host. Invalid urls with 100+ dots (.) in host could give StackOverflowError in pattern matching.
* Elements_used field now only takes first 1024 characters. Can happen when misusing the 'rel' HTML tag with 100's of keywords.
* Add zenodo file by @VictorHarbo in https://github.com/netarchivesuite/warc-indexer/pull/10<br>
[![DOI](https://zenodo.org/badge/1013711589.svg)](https://doi.org/10.5281/zenodo.18183415)

3.3.1
-----

source_file and source_file_path are again set correct as there were in version 3.2.0. 

3.3.0
-----

* Upgrade to Apache Tika 2, which significantly changes metadata field naming and usage.
* Upgraded Nanite to Apache Tika 2, and version 1.5.0-111.
* Added support for JSONL output via a command-line option (`--output-format`) for local and Hadoop modes (`--jsonl`).
* Moving from ElasticSearch to OpenSearch [#269](https://github.com/ukwa/webarchive-discovery/pull/269)
* Add support for resource WARC records (produced by e.g. warcit) [#270](https://github.com/ukwa/webarchive-discovery/pull/270)
* Host links validation [#283](https://github.com/ukwa/webarchive-discovery/pull/283)


3.2.0
-----

(UNRELEASED)

* Updated many dependencies, in particular Solr to 8.7.0.
* Cut large, experimental packages out of the main build (NPL etc.) for now.
* Add support for ElasticSearch [#249](https://github.com/ukwa/webarchive-discovery/pull/249)


3.1.0
-----

* Removed previously deprecated hash-based-ID code to further simplify the indexer code.
* Move as much code as possible out of the main Indexer class to the Payload or Text analyser classes.
* Separate Standard and 'Kitchen Sink' build. [#183](https://github.com/ukwa/webarchive-discovery/issues/183)
* Switch to using `java.util.ServiceLoader` pattern so we can manage build artefacts and dependencies more easily [#189](https://github.com/ukwa/webarchive-discovery/pull/189)
* Update to Nanite 1.3.2-94 for the bugfixed container signature file and to reduce dependency size.
* Prevent duplicate values for multi-valued fields [#192](https://github.com/ukwa/webarchive-discovery/issues/192)
* Add optional OSCAR4 chemical compound extractor [#163](https://github.com/ukwa/webarchive-discovery/issues/163)
* Set author to be multivalued in Solr 7 schema [#191](https://github.com/ukwa/webarchive-discovery/pull/191)
* Updated to requiring Java 8 [#193](https://github.com/ukwa/webarchive-discovery/issues/193)
* Updated to Apache Tika 1.24
* Ensure wayback_date is padded correctly [#211](https://github.com/ukwa/webarchive-discovery/pull/211)
* Ensure we remain compatible with Solr schemas with single-valued author fields as well as arrays [#217](https://github.com/ukwa/webarchive-discovery/pull/217).
* Update MDX prototype to extract fields as compressed JSONL rather than send to Solr.
* Update to latest version (2.10.3) of Jackson JSON parser/writer tools.
* Decode chunked transfer encoding payloads.
* Add hash mismatches as a 'parse error' field rather than blocking further parsing and throwing an exception.
* Extract compressed record length when performing CDX indexing.
* Skip probably `OPTIONS` records when CDX indexing (arising from web-rendered recordings of e.g. Twitter)
* Add heuristic check for chunked content [#220](https://github.com/ukwa/webarchive-discovery/pull/220).
* Decompress and dechunk fixes [#232](https://github.com/ukwa/webarchive-discovery/pull/222).

3.0.0
-----

**NOTE** The changes to the schema mean this version is not compatible with 2.1.0 indexes. We've also moved to Java 7.

* Validation/statistics for WARC file name matching rules, given a list of WARC file names 
* Added some experimental face detection code with tests.
* Fixed licence headers #182
* Switched from tabs to spaces #173
* New folder with  Solr 7 schema.xml and solrconfig. All fieldtypes converted to Solr 7. Field content changed to single valued (only in this folder)
* Solr 7: highlight component added on field content.
* Solr 7: solrconfig.xml Improved ranking and search in a few more fields with boost.
* Solr 7: Tweaking of merge/memory parameters etc. to improve performance. (most on index time).
* Solr 7: A few fields with docVal are now stored="false" since they will still be retrieved by a query. (saving index space)
* New solr field 'redirect_to_norm'. Will only be used for redirect HTTP 3xx status codes and empty for other statuses. So no change unless you index HTTP 3xx codes. 
* Time-limiting for processing using Threads now allows the JVM to exit upon overall completion #149
* New solr field 'redirect_to_norm'. Will only be used for redirect HTTP 3xx status codes and empty for other statuses. So no change unless you index HTTP 3xx codes.
* Refactored and extended URL-normalisation [#115](https://github.com/ukwa/webarchive-discovery/issues/115) and [#119](https://github.com/ukwa/webarchive-discovery/issues/119)
* Updated performance instrumentation, with break down of time used on common file types
* Switched to docValues for most fields [#51](https://github.com/ukwa/webarchive-discovery/issues/51)
* Switched to separate fields for the source file and offset references, and dropped the _s suffix.
* No docValues for crawl_dates due to an apparent bug in Solr [#64](https://github.com/ukwa/webarchive-discovery/issues/64)
* Fixed bug in command-line client where final set of documents were not being submitted to Solr.
* Added and filled resource_name field.
* Made first_bytes shingler optional.
* Non-existant elements crop up in elements_used for plain text [#35](https://github.com/ukwa/webarchive-discovery/issues/35)
* Date-based partial updates not working [#64](https://github.com/ukwa/webarchive-discovery/issues/64)
* Added Map-Reduce tools to generate 'MDX' (Metadata inDeX) sequence files, for resolving revisits and generating datasets of samples and stats. See [#65](https://github.com/ukwa/webarchive-discovery/issues/65) and [#16](https://github.com/ukwa/webarchive-discovery/issues/16).
* Fix generator extraction [#58](https://github.com/ukwa/webarchive-discovery/issues/58)
* In MDX, extract audio/video metadata for analysis. [#67](https://github.com/ukwa/webarchive-discovery/issues/67)
* Default to storing text in the MDX rather than stripping it.
* Attempt to improve link extraction via MDX  [#16](https://github.com/ukwa/webarchive-discovery/issues/16)
* Switch to Java 7 (required by Tika > 1.10) [#69](https://github.com/ukwa/webarchive-discovery/issues/69)
* Updated to Tika 1.17, Solr 5.5.4, Nanite 1.3.1-94, OpenWayback 2.3.2.
* Deprecated usage of collapse-by-hash mode (i.e. use `use_hash_url_id=false` now) as using updates in this way scales poorly for us.
* Store host in surt form, and the url path and the status code [#81](https://github.com/ukwa/webarchive-discovery/issues/81)
* Switched to loading test resources via the classpath [#54](https://github.com/ukwa/webarchive-discovery/issues/54)
* Added an improved high-level `type` field intended to supersede `content_type_norm` [#82](https://github.com/ukwa/webarchive-discovery/issues/82)
* Fixed bug where `application/xhtml+xml` was _not_ getting classified as `type:Web Page` and `content_type_norm:html` [#83](https://github.com/ukwa/webarchive-discovery/issues/83).
* Switch date strings to integers where appropriate [#97](https://github.com/ukwa/webarchive-discovery/issues/97)
* Use a single-valued primary `hash` field and move option of multiple values to `hashes` field [#95](https://github.com/ukwa/webarchive-discovery/issues/95)
* Extend annotations mechanism to allow source file prefix as a scope [#96](https://github.com/ukwa/webarchive-discovery/pull/96)
* And various minor bugfixes. See the [3.0.0 Release Milestone](https://github.com/ukwa/webarchive-discovery/milestone/6) for further details.
* Source_file_path field added. (full path to warc-file)
* Images (optional) Exif gps,version extraction and height/width  of images indexed.
* Images links exctrated to new field
* new solr field: index_time
* Two new fields from warc-header: warc_key_id, warc_ip
* More field values extracted for revisit records.
* Usage of annotations from config file [#113](https://github.com/ukwa/webarchive-discovery/issues/113)
* Add user supplied Archive-It Solr fields (collection, collection_id, institution) [#129](https://github.com/ukwa/webarchive-discovery/pull/129)
* Ensure time-zones are applied correctly based on UTC crawl timestamp [#142](https://github.com/ukwa/webarchive-discovery/issues/142)
* Pruning of invalid tag names extracted by JSoup [#143](https://github.com/ukwa/webarchive-discovery/issues/143)
* Add `resourcename_facet` to Solr schema to allow for faceting on resourcename.

2.1.0
-----

* Explicit client commits should be optional (in command-line version) [#43](https://github.com/ukwa/webarchive-discovery/pull/43)
* Performance instrumentation [#46](https://github.com/ukwa/webarchive-discovery/pull/46)
* Reduced schema to required fields only [#49](https://github.com/ukwa/webarchive-discovery/pull/49)
* The TikaInputStream must be closed to closed to clean up temp files [#50](https://github.com/ukwa/webarchive-discovery/pull/50)
* Empty terms should not be added [#55](https://github.com/ukwa/webarchive-discovery/pull/55)
* Switched HTML links extraction from String join/split on space to String[] [#52](https://github.com/ukwa/webarchive-discovery/pull/52)
* Multiple minor issues [#56](https://github.com/ukwa/webarchive-discovery/pull/56)
  * Instrumentation has been added to a lot of code parts and the resulting overview has been enhanced with percentages of overall time used.
  * The Tika language detection speed improvement [Tika #29](https://github.com/apache/tika/pull/29) has been temporarily copied in order to benefit from the speed without having to use the yet-unreleased Tika 1.8.
  * Some trivial speed-improvements were added by replacing String.replaceAll with precompiled Patterns.
  * Extraction of meta-data from the ARC path has been added: ARCNameAnalyser. The unit test demonstrates how job-names and other data can be extracted.
  * Optional link and URL normalisation [yika #60](https://github.com/ukwa/webarchive-discovery/pull/60)

2.0.0
-----

* TBA

1.1.1
-----
Up to this release, there were two development strands, held on distinct branches:

* master: This is our production version, which does full-text indexing but does not extract many facets.
* adda-discovery: This is our development version, where we are experimenting with new facets and features to see what other useful aspects of the content we can make available for indexing.

The 1.1.1 release brought these two together, and addressed these issues: https://github.com/ukwa/warc-discovery/issues?milestone=1&state=closed


