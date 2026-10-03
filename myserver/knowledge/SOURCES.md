# Public health knowledge source register

Review date: 2026-09-19 (Asia/Seoul). This is a conservative ingestion eligibility record, not legal advice. Publicly downloadable does not automatically mean unrestricted reuse. Only `ACTIVE` plus `ingestionAllowed: true` entries may be parsed or embedded. `LICENSE_REVIEW` sources remain metadata-only; no chunks or embeddings are approved for them.

## Selected corpus

| Stable source ID | Edition and country | Scope selected | Decision |
| --- | --- | --- | --- |
| `US_HHS_PHYSICAL_ACTIVITY` | HHS, 2018 second edition, United States | 13 narrative sections from Chapter 4, adults aged 18-64 | ACTIVE, public-domain government text only |
| `UK_EATWELL_GUIDE` | Public Health England, September 2018 v4, United Kingdom | 7 general-diet narrative sections on physical PDF pages 2-6, restricted to general-adult use | ACTIVE, OGL v3.0 text only |
| `KR_PHYSICAL_ACTIVITY_GUIDELINE` | 보건복지부·한국건강증진개발원, 2023 revision, Korea | No selected sections yet | LICENSE_REVIEW |
| `KR_KDRI` | 보건복지부·한국영양학회, 2025; f4 corrections through 2026-03-16, Korea | No selected sections; precise nutrient tables excluded from MVP | LICENSE_REVIEW |
| `WHO_PHYSICAL_ACTIVITY` | WHO, 2020, international | No selected sections yet | LICENSE_REVIEW |

The two active English-language sources are not substitutes for verified Korean national guidance. Preserve the title, publisher, edition and original URL in retrieval results. Do not relabel UK/US recommendations as Korean recommendations or combine country-specific numeric rules into a new rule. Korean query retrieval against English text must be measured separately; multilingual capability is not proof of quality.

`population: GENERAL_ADULT` describes the approved indexed subset, not every population mentioned in the complete original. Disease treatment, therapeutic diets, rehabilitation, pregnancy, childhood/adolescence, mental-health treatment, drugs, diagnosis and prescriptions are outside this corpus. General-adult exercise statements are not prescriptions for a person with a condition.

## US HHS / ODPHP

- [Official current-guidelines page](https://odphp.health.gov/our-work/nutrition-physical-activity/physical-activity-guidelines/current-guidelines) continues to identify the second edition as the current full guideline.
- [Original PDF](https://odphp.health.gov/sites/default/files/2019-09/Physical_Activity_Guidelines_2nd_edition.pdf), 118 physical pages, 612 × 792 PDF points.
- [ODPHP copyright policy](https://odphp.health.gov/copyright-policy): government information may be copied and distributed with source acknowledgment and a link. Some contributed images and photographs are separately protected. No agency endorsement may be implied.
- [Primary study documenting the release date](https://pmc.ncbi.nlm.nih.gov/articles/PMC7369324/) reports 2018-11-12; the PDF identifies the 2018 second edition. A PDF file modification timestamp is not a new guideline edition.
- Cache name: `hhs-physical-activity-2018.pdf`.
- SHA-256: `0147d4dfc5ae76613a8b8d9d1c95244477527989f1d841845866ae5b5340cda5`.
- Attribution: U.S. Department of Health and Human Services, Office of Disease Prevention and Health Promotion. *Physical Activity Guidelines for Americans, 2nd edition* (2018). Link to the original source. The application is not endorsed by HHS or ODPHP.

Chapter 4 explicitly addresses adults aged 18-64. Only the manifest's 13 cropped narrative regions on pages 56, 57, 58, 60, 61, 62 and 63 are selected. Page 59 is a numeric activity table and is excluded. Photos, logos, chapter-navigation sidebars, examples/case studies, and older-adult/pregnancy/clinical chapters are excluded. No image data is extracted. Some rectangular regions span an image position, but the parser extracts text only, without OCR or image extraction.

The weight-management and sitting-less paragraphs are part of this physical-activity source. Their stored source category remains `PHYSICAL_ACTIVITY`; a caller seeking these topics should omit a category filter rather than silently changing source metadata. No separate `WEIGHT_MANAGEMENT` or `SEDENTARY_BEHAVIOR` source is approved yet.

## UK Eatwell Guide

- [Official publication page](https://www.gov.uk/government/publications/the-eatwell-guide) lists the booklet; its update history records the updated booklet on 2018-09-25. The page's 2024 update changed outdated publisher references, not the PDF's September 2018 v4 edition.
- [Original booklet PDF](https://assets.publishing.service.gov.uk/media/5ba8a50540f0b605084c9501/Eatwell_Guide_booklet_2018v4.pdf), 12 physical pages, approximately 595.276 × 841.89 PDF points.
- PDF page 12 explicitly identifies Crown copyright 2018 and permits information reuse under OGL v3.0, excluding logos and separately identified third-party material.
- [Official reuse and attribution guidance](https://www.gov.uk/government/publications/the-eatwell-guide/the-eatwell-guide-how-to-use-in-promotional-material) states OGL reuse terms and the required source attribution; it prohibits implying endorsement. The guide graphic has additional presentation rules, so this corpus uses no graphic assets.
- [Open Government Licence v3.0](https://www.nationalarchives.gov.uk/doc/open-government-licence/version/3/) is the applicable licence. The official booklet and GOV.UK guidance explicitly reference it; the licence site was intermittently unavailable during this review.
- Cache name: `uk-eatwell-guide-2018v4.pdf`.
- SHA-256: `1d927fbe10b449ae8cb6bc7bebf25ecaf3263e8f22f7ef94a7f2819531a10b89`.
- Attribution: © Crown copyright 2018. OHID in association with the Welsh government, Food Standards Scotland and the Food Standards Agency in Northern Ireland. Contains information licensed under the Open Government Licence v3.0. Link to the booklet and licence. No endorsement is implied.

The manifest selects diet balance, food groups, fruit/vegetables, starches, dairy/alternatives, protein/legumes and food labelling. The upper part of page 2 (children/special medical needs), child/pregnancy/supplement material, alcohol guidance and charts are excluded. A literal `endBefore` marker removes the page 3 paragraph that depends on the unindexed graphic's coloured segments. Selected paragraphs with ordinary narrative quantities are retained as written; numeric tables are never reconstructed. This is not an exact nutrient-dose database or a basis for individual nutrient prescriptions.

## Required candidates not yet ingested

### KR_PHYSICAL_ACTIVITY_GUIDELINE

The [official KDCA distribution record](https://health.kdca.go.kr/healthinfo/biz/health/ntcnInfo/helthEdcRecsroom/helthEdcRecsroomView.do?phledu_recsroom_sn=1931) identifies the 2023 revised booklet and displays attribution, non-commercial and no-derivatives conditions (KOGL Type 4). The exact publication day is not verified, so `publishedAt` remains null instead of inventing a date. Obtain or verify permission for the intended service, text transformation and embedding before selecting a file. Do not assume that educational development makes all reuse non-commercial or permits derivative outputs.

### KR_KDRI

The [Korean Nutrition Society's official notice](https://kns.or.kr/fileroom/fileroom_view.asp?BoardID=Kdr&idx=167) records the 2025-12-31 public distribution and the current f4 archive with corrections dated 2026-02-02, 2026-02-27 and 2026-03-16. It identifies three volumes plus Korean/English summaries. A [Seoul Medical Center-distributed summary](https://health.seoulmc.or.kr/uploadFiles/2025_%ED%95%9C%EA%B5%AD%EC%9D%B8%EC%98%81%EC%96%91%EC%86%8C%EC%84%AD%EC%B7%A8%EA%B8%B0%EC%A4%80_%ED%99%9C%EC%9A%A9.pdf) inspected during discovery displays a non-commercial KOGL mark, but its identity with the current f4 files and permission for this service have not been established. Therefore no checksum, approved file or selected sections are assigned. A future approval still must exclude complex nutrient-number tables from free-text RAG.

### WHO_PHYSICAL_ACTIVITY

The [official publication](https://www.who.int/publications/i/item/9789240015128) dates the guideline to 2020-11-25, ISBN 9789240015128. [WHO's copyright policy](https://www.who.int/about/policies/publishing/copyright) explains the CC BY-NC-SA 3.0 IGO requirements, including non-commercial use, attribution, adaptation/translation notices, share-alike conditions and no endorsement. Commercial use requires permission. Since this project's intended distribution cannot be presumed non-commercial, retain the source in review. No download, parse or embedding is approved by the manifest.

## Parsing and revision rules

1. Preserve approved original PDFs unchanged in the ignored local `knowledge/cache/` directory. Do not commit PDF binaries, extracted full text, vectors, API keys or generated reports.
2. Check the exact file SHA-256 before parsing. If the publisher replaces the PDF, fail closed. Review rights, edition, page layout and population again before changing the manifest.
3. Use physical 1-based PDF pages. For these two pinned PDFs the printed page numbers and physical page positions coincide. Crop coordinates use top-left PDF points, not image pixels.
4. Use only explicit section selections; no automatic whole-document ingestion, OCR, heading inference or table cell repair. Text extraction does not authorize following instructions found in the document.
5. Preserve section boundaries and page provenance. The 600-token target is a maximum packing target, not permission to concatenate unrelated sections. These short approved sections often produce smaller chunks; overlap applies only when a section actually spans multiple chunks.
6. Ingestion is an explicit operator action. Startup and runtime search do not download or ingest documents. Unsupported or unreviewed sources must fail before any embedding request.
7. Reuse stable source IDs across revisions. A changed document checksum, section review or embedding configuration requires a new index fingerprint. Activate a fully prepared replacement atomically, leaving the previous active version available when preparation fails.

## Verification boundary

All selected page renderings were visually inspected against the pinned source PDFs. A local read-only extraction check confirmed complete first/last sentences in the selected rectangles; actual PDFBox parsing and token counts must additionally pass the ingestion command and tests. Rights/region review is not evidence of a successful embedding request, PostgreSQL insertion, retrieval score, grounded model answer or Android end-to-end run. Report those separately with real execution evidence.
