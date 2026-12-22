## DOTCMS BACKPORT LIST

This maintenance release includes the following code fixes:

Release-25.07.10 LTS

1. https://github.com/dotCMS/core/issues/32578 : Special characters in key being removed for a key value field on a content type #32578
2. https://github.com/dotCMS/core/issues/32545 : api/v1/workflow/actions/default/fire/PUBLISH not respecting default value #32545
3. https://github.com/dotCMS/core/issues/32583 : NPE in on content edit (Not on Beta version) when content type named "Event" lacks calendar fields #32583
4. https://github.com/dotCMS/core/issues/33006 : Backport security fix to LTSs #33006
5. https://github.com/dotCMS/core/issues/32989 : Upgrade Tomcat to Latest Version 9 Patch Release #32989
6. https://github.com/dotCMS/core/issues/32929 : Core: Create user not set user role #32929
7. https://github.com/dotCMS/core/issues/33093 : Update image reference breaking out build #33093
8. https://github.com/dotCMS/core/issues/33031 : Reset Approvals sub-action not working as expected #33031
9. https://github.com/dotCMS/core/issues/32224 : UVE Query Parameters Are Being Filtered Breaking Widget Logic #32224
10. https://github.com/dotCMS/core/issues/33138 : Add Step Id to GET /api/v1/workflow/tasks/history/comments/{contentletIdentifier} endpoint #33138
11. https://github.com/dotCMS/core/issues/32860 : dotcms.log file stops receiving log data #32860
12. https://github.com/dotCMS/core/issues/33628 : [TASK] Update java-base to include native java.net.http module #33628
13. https://github.com/dotCMS/core/issues/33473 : [DEFECT] Putting host in 404 cache when it actually exists and it's active #33473
14. https://github.com/dotCMS/core/issues/33302 : [DEFECT] Cache Provider Init problem #33302
15. https://github.com/dotCMS/core/issues/33265 : [FEATURE] disregard common query params as Page Cache keys #33265
16. https://github.com/dotCMS/core/issues/33255 : Stackoverflow error during startup when trying to migrate from earlier version to later ones because of contentlets living on System Host #33255
17. https://github.com/dotCMS/core/issues/32802 : Long file names in the list view are clipped instead of being truncated gracefully #32802
18. https://github.com/dotCMS/core/issues/33617 : [FEATURE] Ability to update user email via REST API (PUT /api/v1/users/{id}) #33617
19. https://github.com/dotCMS/core/issues/33096 : Content Editor: References tab #33096
20. https://github.com/dotCMS/core/issues/32581 : Apply a recommended fix for SQL Injection in dotCMS/core #32581
21. https://github.com/dotCMS/core/issues/33768 : [TASK] Backport security issue 482 #33768
22. https://github.com/dotCMS/core/issues/33767 : [TASK] Backport security fix #33767
23. https://github.com/dotCMS/core/issues/34278 : [DEFECT] PublisherQueueJob (StatefulJob) updates Elasticsearch index but fails to commit DB changes when processing large batches #34278
24. https://github.com/dotCMS/core/issues/33434 : [DEFECT] #editContentlet macro doesn't properly escape apostrophes #33434 
25. https://github.com/dotCMS/core/issues/34163 : Fix Apache Tika XXE CVE-2025-66516 #34163
26. https://github.com/dotCMS/core/issues/34954 : security: upgrade Apache Tomcat to 9.0.113+ to fix CVE-2025-66614 #34954
27. https://github.com/dotCMS/core/issues/34749 : Publishing queue: clicking pending bundle redirects to Users/first tab instead of bundle details #34749
28. https://github.com/dotCMS/core/issues/34130 : [DEFECT] Incorrect and repeated titles for Site Search results [Url Mapped Content] #34130
29. https://github.com/dotCMS/core/issues/33908 : Content Import Fails Silently When Importing Large CSV Files (Struts Request Recycling Issue Causes Backend Exception) #33908
30. https://github.com/dotCMS/core/issues/34212 : fix: Add FIPS mode detection and auto-disable APR SSL Engine #34212
31. https://github.com/dotCMS/core/issues/34888 : Rules include endpoint improve Error Message : return proper HTTP error (400/404) for invalid id instead of server error #34888
32. https://github.com/dotCMS/core/issues/34786 : Disable exposed /api/application.wadl endpoint #34786
33. https://github.com/dotCMS/core/issues/35235 : fix(security): Upgrade vulnerable dependencies flagged by OWASP Dependency Check #35235
34. https://github.com/dotCMS/core/issues/35568 : fix(lang-var-migration): unique_fields duplicate key cascades and aborts entire migration transaction #35568
35. https://github.com/dotCMS/core/issues/35793 : deps: bump Apache Tomcat 9.0.113 → 9.0.118 (resolves 6 published CVEs) #35793
36. https://github.com/dotCMS/core/issues/35536 : Basic Auth plugin issue: SpeedyAssetServlet rejects anonymously-readable assets when an unrelated Basic Authorization header is present #35536
37. https://github.com/dotCMS/core/issues/36147 : Saving contentlets with many-to-many relationship fields and large related-content volumes is extremely slow #36147
38. https://github.com/dotCMS/core/issues/33784 : [DEFECT] Full cache flush shutdown h22 threadpool #33784
39. https://github.com/dotCMS/core/issues/33645 : [DEFECT] NPE when fetching content via content api with depth 3 and high limit #33645
40. https://github.com/dotCMS/core/issues/35896 : fix(security): upgrade Bouncy Castle 1.70 → 1.84 (CVE-2025-14813) #35896
41. https://github.com/dotCMS/core/issues/36739 : Remove repackaged dot.commons-io dependency (CVE-2024-47554 follow-up to #35235) #36739
42. https://github.com/dotCMS/core/issues/36592 : security: upgrade Apache Tomcat 9.0.118 → 9.0.120 on main #36592
43. https://github.com/dotCMS/core/issues/34454 : [TASK] Optimize heavy SQL queries #34454
44. https://github.com/dotCMS/private-issues/issues/651 : Stored XSS → RCE: low-priv backend user name bypasses Xss filter, runs in admin session, deploys OSGi bundle #651
45. https://github.com/dotCMS/private-issues/issues/642 : sec: Privilege Escalation + RCE via OSGi bundle upload (low-priv backend user → CMS Administrator) #642
46. https://github.com/dotCMS/core/issues/36851 : Native, configurable HTML minification in the core rendering engine #36851
47. https://github.com/dotCMS/core/issues/37085 : Upgrade BouncyCastle to 1.85 across all three bundled locations (CVE-2026-59638) #37085
48. https://github.com/dotCMS/core/issues/34435 : [DEFECT] Portlet cache throws an error when using the Redis cache provider #34435
49. https://github.com/dotCMS/core/issues/37252 : Backport private-issues/issues/668 into 25.07 #37252
50. https://github.com/dotCMS/core/issues/37603 : Binary field stuck on infinite loading spinner when creating new content (legacy Dojo/JSP editor) #37603
51. https://github.com/dotCMS/core/issues/35996 : security(deps): upgrade bundled DOMPurify in TinyMCE / Monaco / Swagger UI assets (CVE-2025-26791 follow-up) #35996
52. https://github.com/dotCMS/core/issues/37956 : Backport the AWS SDK v1 upgrade (#37904) into 25.07 LTS #37956
53. https://github.com/dotCMS/core/pull/37474 : fix(network): handle IPv6 addresses in IPUtils checks #37474
54. https://github.com/dotCMS/core/pull/37549 : fix(velocity): harden SecureIntrospector restricted-class coverage #37549
55. https://github.com/dotCMS/core/pull/37947 : fix(webdav): confine temp storage writes to the temp directory #37947
56. https://github.com/dotCMS/core/pull/38101 : fix(rest): require admin and Maintenance portlet to tail log files #38101
57. https://github.com/dotCMS/core/issues/37592 : Remove pgjdbc-ng and PostgresPubSubImpl (superseded by JDBCPubSubImpl) #37592
58. https://github.com/dotCMS/core/pull/37626 : chore(deps): bump six libraries with published security fixes #37626
59. https://github.com/dotCMS/core/pull/38023 : fix(publishing): validate bundle receipt and restrict endpoint management #38023
60. https://github.com/dotCMS/core/pull/38095 : chore(push-publish): remove leftover debug logging #38095
61. https://github.com/dotCMS/core/pull/38099 : fix(achecker): validate request values and harden the embedded database access #38099
62. https://github.com/dotCMS/core/pull/38097 : fix(workflow): record the requesting user on bulk task actions #38097
63. https://github.com/dotCMS/core/pull/38114 : fix(workflows): encode scheme, step and action names in legacy admin JSPs #38114
64. https://github.com/dotCMS/core/pull/38106 : chore(push-publish): compare endpoint keys with MessageDigest.isEqual #38106
65. https://github.com/dotCMS/core/pull/38113 : fix(folders): require EDIT on the source folder when moving it #38113
66. https://github.com/dotCMS/core/pull/38077 : fix(permissions): require EDIT_PERMISSIONS before PermissionAjax changes an asset's permissions #38077
67. https://github.com/dotCMS/core/pull/38121 : fix(publishing): check permissions before deleting push history #38121
68. https://github.com/dotCMS/core/pull/38096 : fix(containers): restrict sortContentletsBy to the supported sort columns #38096
69. https://github.com/dotCMS/core/pull/38126 : fix(legacy-ui): check user permissions in legacy Ajax and Struts handlers #38126
70. https://github.com/dotCMS/core/pull/38112 : fix(rest): validate remote URL targets and redirects up front; align role membership reads #38112
71. https://github.com/dotCMS/core/pull/38107 : fix(graphql): scope response cache entries to the caller and request context #38107
72. https://github.com/dotCMS/core/pull/38128 : fix(rest): return lock owner name to back-end users and normalize forgot-password response #38128
73. https://github.com/dotCMS/core/pull/38149 : fix(publishing): require access rules for uploaded bundles and plugin jars in received bundles #38149
74. https://github.com/dotCMS/core/pull/38127 : fix(tags): check the user's permissions when deleting tags #38127
75. https://github.com/dotCMS/core/pull/38098 : feat(apps): manage Apps configuration as an administrator setting #38098
76. https://github.com/dotCMS/core/pull/38120 : fix(users): only a CMS Administrator can change a user's roles #38120
77. https://github.com/dotCMS/core/pull/38178 : fix(js): load JavaScript modules through the content API #38178
78. https://github.com/dotCMS/core/pull/38176 : fix(docker): update the JDK truststore in the image #38176 #999
79. https://github.com/dotCMS/core/pull/38083 : chore(saml): bump com.dotcms.samlbundle to 26.10.17 #38083 #725
80. https://github.com/dotCMS/core/pull/36591 : fix(saml): return front-end users to the requested page after login (validate the post-login destination) #36591 #879
81. https://github.com/dotCMS/core/pull/38296 : fix(docker): block the compromised eMudhra intermediate CAs in the JDK #38296 #999
82. https://github.com/dotCMS/core/pull/38278 : chore(deps): bump Tomcat to 9.0.123 #38278 #38276
83. https://github.com/dotCMS/private-issues/issues/1037 : chore(deps): upgrade Angular to 19.2 and Nx to 20 in core-web #1037
84. https://github.com/dotCMS/private-issues/issues/1023 : chore(deps): bump jackson-databind to 2.18.12 (core) and 2.21.8 (Tika bundle) #38277 #1023
85. https://github.com/dotCMS/private-issues/issues/886 : view_contentlet_popup_inc.jsp: escape contentlet title and WYSIWYG value in the content preview popup #38219 #886
86. https://github.com/dotCMS/private-issues/issues/735 : Missing authorization, push-publishing endpoint reads (EndpointResource) #38286 #735
87. https://github.com/dotCMS/private-issues/issues/733 : Stored XSS, template title htmlTitle (TemplateResource / TemplateHelper) #38146 #733
88. https://github.com/dotCMS/private-issues/issues/703 : SSTI: file-convention endpoints /api/vtl/{folder} & /api/js/{folder} skip the Scripting Developer role check #38350 #703
89. https://github.com/dotCMS/private-issues/issues/888 : Struts PublishContainersAction and PublishLinksAction: any back-end user publishes any container or menu link  #38362 #888
90. https://github.com/dotCMS/private-issues/issues/877 : legacy-custom-field.jsp: contentlet field values break out of an inline script, stored XSS in the edit screen  #38301 #877
91. https://github.com/dotCMS/private-issues/issues/992 : MultiPartRequestSecurityWebInterceptor: case-sensitive content-type check lets a capitalised Multipart/Form-Da #38214 #992
92. https://github.com/dotCMS/private-issues/issues/750 : [GLM AI Scanner] Contributor-level authentication takeover via UserHandler user import in push-publish bundles #38253 #750
93. https://github.com/dotCMS/private-issues/issues/711 : dotAI embeddings endpoint evaluates attacker-controlled Velocity as system user (SSTI) → credential theft #38115 #711
94. https://github.com/dotCMS/private-issues/issues/897 : REST /v1/system/request-draining-test: test resource shipped enabled, any authenticated user can pin servlet t #38255 #897
95. https://github.com/dotCMS/private-issues/issues/875 : Workflow fire with individualPermissions removes a contentlet's permissions without EDIT_PERMISSIONS #38244 #875
96. https://github.com/dotCMS/private-issues/issues/839 : Ubaid Raza F1: Rule-engine authorization fail-open + session-attribute injection → cookieless admin authentica #38224 #839
97. https://github.com/dotCMS/private-issues/issues/840 : Ubaid Raza F2: SiteSearchAjaxAction inherits CMS-Maintenance index-management methods behind the weaker site-s #38180 #840
98. https://github.com/dotCMS/private-issues/issues/985 : WorkflowHelper.getContentletByIdentifier resolves content without a READ check (swallows DotSecurityException, #38269 #985
99. https://github.com/dotCMS/private-issues/issues/880 : Redis cache and pub/sub codec (DotObjectCodec, RedisProvider): unfiltered Java deserialization gives code exec #38359 #880
100. https://github.com/dotCMS/private-issues/issues/734 : Missing permission check, container content render by identifier (ContainerResource) — working content without #38321 #734
101. https://github.com/dotCMS/private-issues/issues/884 : REST /v1/contentrelationships: anonymous read of every related contentlet, loaded as the system user (7.5 High #38252 #884
102. https://github.com/dotCMS/private-issues/issues/893 : DWR ContentletAjax.saveContent: copies any File Asset's binary into the caller's content through a system-user #38310 #893
103. https://github.com/dotCMS/private-issues/issues/955 : 2026 Pentest (Federal Home Loan Bank of Dallas): H1 Stored XSS in content titles and template titles, runs in  #38155 #955
104. https://github.com/dotCMS/private-issues/issues/841 : Ubaid Raza F3: Portlet authorization check in the Struts/portlet layer is commented out (7.1 High) #38181 #841
105. https://github.com/dotCMS/private-issues/issues/894 : Struts EditContentletAction: sibling contentlet is loaded as the system user and its READ check is an empty if #38261 #894
106. https://github.com/dotCMS/private-issues/issues/905 : DWR HostVariableAjax.saveHostVariable: a user who can edit one Site can overwrite and re-parent a Site Variabl #38250 #905
107. https://github.com/dotCMS/private-issues/issues/889 : Struts EditStructureAction: content types are saved with the system user, so READ on a type is enough to rewri #38270 #889
108. https://github.com/dotCMS/private-issues/issues/688 : Cross-user role disclosure (broken object-level authorization) #38311 #688
109. https://github.com/dotCMS/private-issues/issues/960 : 2026 Pentest (Federal Home Loan Bank of Dallas): M5 Session remains valid after logout (session replay) #38265 #960
110. https://github.com/dotCMS/private-issues/issues/1025 : PUT /api/v1/users stores a new password unhashed and skips the password policy #38288 #1025
111. https://github.com/dotCMS/private-issues/issues/984 : Page content-tree and personas REST endpoints have no page-READ check (any authenticated session gets a page's structure #38248 #984
112. https://github.com/dotCMS/private-issues/issues/887 : REST POST /v1/apps/import: Java deserialisation of an uploaded file with no class filter (7.2 High, administrator only) #38271 #887
113. https://github.com/dotCMS/private-issues/issues/758 : [GLM AI Scanner] File extension case bypass: 'shell.JSP' passes blocklist on JSON/WebDAV paths → stored webshell publicl #38247 #758
114. https://github.com/dotCMS/core/issues/35422 : dot-wizard fires workflow action from a previously cancelled wizard #35423 #35422
115. https://github.com/dotCMS/private-issues/issues/906 : REST caches, Redis and JVM info: gated by the Maintenance portlet only, while sibling maintenance endpoints require CMS  #38316 #906
116. https://github.com/dotCMS/private-issues/issues/876 : Velocity $session.setAttribute + REST /api/v1/users/logoutas: any back-end Velocity author becomes CMS Administrator (8. #38110 #876
117. https://github.com/dotCMS/private-issues/issues/850 : [GLM AI Scanner] Struts layer follow-up to #841: maintenance search-and-replace IDOR (instance-wide rewrite) + un gated  #38158 #850
118. https://github.com/dotCMS/private-issues/issues/885 : Content search APIs (/api/content/_search, /api/v1/content/_search): a trailing backslash in the Lucene query makes the  #38285 #885
119. https://github.com/dotCMS/private-issues/issues/689 : Excessive user data exposed to low-privileged back-end users #38145 #689
120. https://github.com/dotCMS/private-issues/issues/706 : Non-admin Scripting User reads and publishes any content as CMS Administrator via bound Velocity viewtool #38108 #38100 #38282 #706
121. https://github.com/dotCMS/private-issues/issues/707 : Widget REST double-evaluation SSTI + anonymous disclosure of administrator credential material #38108 #38100 #38282 #707
122. https://github.com/dotCMS/private-issues/issues/752 : [GLM AI Scanner] Anonymous SSTI toolbox chain: credential disclosure ($config), system-user content access ($filetool), filesystem enumeration ($macro) + LinkChecker internal-network SSRF (no subnet guard) #38085 #752
123. https://github.com/dotCMS/private-issues/issues/842 : Ubaid Raza F4: Story Block reference hydration uses the system user, bypassing contentlet read permissions (6.5 Medium) #38222 #842
124. https://github.com/dotCMS/core/issues/5818 : allow to disable basic auth on WebResource #38090 #5818
125. https://github.com/dotCMS/private-issues/issues/1056 : Struts workflow-task writes and contentlet import run with no permission check (#850 Findings 3 and 4, not covered by the #841 gate) #38443 #1056
126. https://github.com/dotCMS/private-issues/issues/1026 : Starter export includes the company key, which decrypts push-publishing endpoint secrets #38435 #1026
127. https://github.com/dotCMS/private-issues/issues/1027 : JavaScript module import through //<site>/application/ reads another site's admin-only modules as the system user #38483 #1027
128. https://github.com/dotCMS/private-issues/issues/790 : [GLM AI Scanner] Notification cross-user read (allusers=true) + password-reset single-use race + bundle same-name cross-user clobber (+minor CSV formula storage) #38494 #790
129. https://github.com/dotCMS/private-issues/issues/1012 : Ubaid Raza: Quartz ContentImportThread imports as system user (content-permission bypass) #38411 #1012
130. https://github.com/dotCMS/core/issues/37980 : chore(deps): upgrade graphql-java from 17.5 (CVE-2024-40094) #38430 #37980
131. https://github.com/dotCMS/private-issues/issues/770 : Velocity sandbox escape via Tomcat InstanceManager → bundled BeanShell interpreter (arbitrary Java and OS commands) — verify on current releases #38060 #38087 #770
132. https://github.com/dotCMS/private-issues/issues/952 : Velocity $request.getRequest() returns the container's RequestFacade, so the session attribute deny list in VelocityRequestWrapper can be bypassed (8.8 High) #38405 #952
133. https://github.com/dotCMS/private-issues/issues/723 : Velocity sandbox: proactively extend SecureIntrospector deny-list (javax.naming, MethodHandle, ProcessHandle, Desktop) + resolve whitelist/allow-by-default posture #38438 #723
134. https://github.com/dotCMS/private-issues/issues/845 : Ubaid Raza F7: Missing authorization on five of the eight /api/integrity/* endpoints (5.4 Medium) #38346 #845
135. https://github.com/dotCMS/private-issues/issues/898 : Struts EditCategoryAction delete: category permissions and tree links are removed before the EDIT check, and the deletes stick (6.5 Medium) #38315 #898
136. https://github.com/dotCMS/private-issues/issues/643 : sec: harden portlet-only gated methods in RoleAjax (follow-on to #640) #36345 #643
137. https://github.com/dotCMS/private-issues/issues/712 : Back-end login filter bypass via lower-case %2e exposes internal JSPs to anonymous users #38431 #712
138. https://github.com/dotCMS/private-issues/issues/872 : Job endpoints don’t check who owns a job #38383 #872
139. https://github.com/dotCMS/private-issues/issues/878 : Content Search (es-search) portlet: contentlet title and raw search response printed unescaped, stored XSS against admins (8.7 High) #38273 #878
140. https://github.com/dotCMS/private-issues/issues/881 : DWR ContainerAjax.checkDependencies: stored XSS from unescaped Container and Template titles in the delete dialog, runs in the administrator's session (8.1 High) #38173 #881
141. https://github.com/dotCMS/private-issues/issues/986 : Workflow names still execute in the step edit dialog and legacy content search (follow-up to #475 / core#38114) #38454 #38479 #986
142. https://github.com/dotCMS/private-issues/issues/991 : StructureAjax.checkDependencies: stored XSS via unescaped container title in the content-type delete dialog, plus unfiltered container-inventory disclosure (8.7 High) #38409 #991
143. https://github.com/dotCMS/private-issues/issues/1002 : Velocity $xslttool: XSLT extension functions run without secure processing → code execution for a Scripting Developer on Java 21 lines (25.07 LTS); blocked on main by the JDK 25 default (8.5) #38367 #1002
144. https://github.com/dotCMS/private-issues/issues/901 : [CRITICAL] LoginFactory.passwordMatch: legacy-format branch accepts the stored value itself as the password (pass-the-hash for SAML-provisioned users, published constant for LDAP/CAS users) #38373 #901
145. https://github.com/dotCMS/private-issues/issues/1019 : REST /api/v1/content/{id}?depth: the caller's related content is written into the shared cached contentlet and served to later readers, anonymous included #38419 #1019
146. https://github.com/dotCMS/private-issues/issues/728 : Port Content API field masking (CONTENT_API_FIELDS_TO_MASK / _TO_HIDE) from 5.1.6.k to core #38148 #728
147. https://github.com/dotCMS/private-issues/issues/857 : Stop returning user email and userId in front-end / anonymous API responses #38148 #38193 #857
148. https://github.com/dotCMS/private-issues/issues/753 : [GLM AI Scanner] Login As admin impersonation (password check validates attacker, not target) + ES search permission-filter bypass via 'permissions:' JSON key + unbounded API-token lifetime #38084 #38279 #753
149. https://github.com/dotCMS/core/issues/37974 : chore(security): remove unused legacy artifacts flagged by image scans (stale package.json, dot.commons-fileupload, dot.httpclient, snakeoil key) #38364 #37974
150. https://github.com/dotCMS/core/issues/37975 : chore(deps): bump log4j to 2.25.4 and jsoup to 1.23.2 in core and the Tika bundle #38369 #37975
151. https://github.com/dotCMS/private-issues/issues/729 : CI: shell injection via unquoted inputs.pr_branch (PR head ref) in link-pr-to-issue workflow #38403 #729
152. https://github.com/dotCMS/private-issues/issues/971 : Increase default password policy: min 15 chars with complexity requirements #34989 #38375 #971
153. https://github.com/dotCMS/private-issues/issues/777 : Implement account lockout, login throttling and alerting on every authentication path (fix for #690, #685, #687; in FD-39801) #38061 #777
154. https://github.com/dotCMS/private-issues/issues/963 : raise the default HSTS max-age to one year and make it configurable #38267 #963
155. https://github.com/dotCMS/private-issues/issues/687 : check the password for logins with no matching account #38567 #687
156. https://github.com/dotCMS/private-issues/issues/1079 : scope the legacy workflow task screen to the calling user #38555 #1079
157. https://github.com/dotCMS/private-issues/issues/1103 : leave the company key out of JSON and of the workflow Velocity context #38571 #1103
158. https://github.com/dotCMS/core/issues/38493 : upgrade guava from 32.0.1-jre to 33.7.2-jre (CVE-2026-102554) #38603 #38493
159. https://github.com/dotCMS/private-issues/issues/1086 : serve the CSV import template from the REST API #38560 #1086
160. https://github.com/dotCMS/private-issues/issues/1115 : log Login As only once it completes and keep the session on a refused request #38604 #1115
161. https://github.com/dotCMS/private-issues/issues/958 : answer password reset requests in constant time #38264 #958
162. https://github.com/dotCMS/private-issues/issues/962 : send the node response header only to requests with credentials #38266 #962
163. https://github.com/dotCMS/private-issues/issues/714 : expose RemoteIpValve trustedProxies and document client address settings #38432 #714
164. https://github.com/dotCMS/private-issues/issues/846 : link checker reads content as the calling user and no longer returns the modifier's email #38531 #846
165. https://github.com/dotCMS/private-issues/issues/1011 : require the bundle owner or an admin to change bundle contents #38480 #1011
166. https://github.com/dotCMS/private-issues/issues/1108 : require a CMS Administrator for the RoleAjax role and layout writes #38521 #1108
167. https://github.com/dotCMS/private-issues/issues/632 : keep only allowlisted query parameters in Content Analytics page URLs #38136 #632
168. https://github.com/dotCMS/private-issues/issues/1051 : DWR cancelContentEdit and BinaryExporterServlet trust a never-written session attribute and act as the system user (delete/read any content) — High / P2 — Ubaid Raza, VR‑042 #38456 #1051
169. https://github.com/dotCMS/private-issues/issues/792 : DWR CalendarAjax.saveEvent: path traversal via form field name → arbitrary file deletion (Ubaid Raza) #38535 #792
170. https://github.com/dotCMS/private-issues/issues/686 : Unauthenticated log injection — forged audit records #38388 #38545 #686
171. https://github.com/dotCMS/private-issues/issues/956 : 2026 Pentest (Federal Home Loan Bank of Dallas): M1 Content Security Policy not implemented #38524 #956
172. https://github.com/dotCMS/private-issues/issues/852 : [GLM AI Scanner] Cross-site content write (new-content branch checks type only, never the host) + ungated Variant API create/promote (working-version poisoning by read-only users) #38170 #852
173. https://github.com/dotCMS/private-issues/issues/755 : Anonymous users can enumerate content live in non-default variants (running experiments) via GraphQL, REST _search +variant:, and /dA — Medium / P3 — zeroninetoo #38408 #38462 #755
174. https://github.com/dotCMS/private-issues/issues/1015 : Page content-tree REST endpoint lists tree rows for content the reader cannot READ #38453 #38596 #1015
175. https://github.com/dotCMS/private-issues/issues/844 : Ubaid Raza F6: DWR TagAjax: any back-end user writes tags onto, and reads tags from, another user's profile (5.4 Medium) #38570 #844
176. https://github.com/dotCMS/private-issues/issues/769 : API token reveal endpoint returns any user's working token without an ownership check (GET /api/v1/apitoken/{id}/jwt) #38059 #769
177. https://github.com/dotCMS/private-issues/issues/751 : [GLM AI Scanner] SSRF via EMA proxyEditModeURL: any back-end user redirects full page-render POST to arbitrary URL — no validation, no allowlist, no subnet check #38423 #751
178. https://github.com/dotCMS/private-issues/issues/1109 : Integrity Checker _fixconflictsfromremote second-order SQL injection (push-publish receiver) — High / P2 — Thiago Escobar, VR‑046 #38522 #1109
179. https://github.com/dotCMS/private-issues/issues/1068 : LoginFactory.doLogin trusts the LDAP pre-authenticator's fallback SUCCESS and never checks the local password of a user the directory does not know #38504 #1068
180. https://github.com/dotCMS/private-issues/issues/737 : System-user lookups in ContainerResource: default-host container fallback + form render creates live content #38395 #737
181. https://github.com/dotCMS/private-issues/issues/959 : 2026 Pentest (Federal Home Loan Bank of Dallas): M4 Back-end JWT lifetime of 1 day #38526 #959
182. https://github.com/dotCMS/private-issues/issues/902 : Session handling: deactivating a user does not end live sessions, and the Maintenance kill-session tools only reach one node and leave remember-me valid (6.4 Medium) #38469 #902
183. https://github.com/dotCMS/private-issues/issues/837 : Enforce the XStream type allowlist (remove the allow-all permission); deprecate non-allowlisted classes in push-publish bundles #38402 #38516 #837
184. https://github.com/dotCMS/private-issues/issues/1059 : Velocity Scripting Developer gate derives the author from the template name, which #parse lets the author choose: forgeable in four view tools, and broken outright in $xslttool and the $macro SQL path #38467 #1059
185. https://github.com/dotCMS/private-issues/issues/988 : Velocity $crypt.decrypt: any template decrypts values stored with the company key, including push-publish auth keys #38568 #988
186. https://github.com/dotCMS/private-issues/issues/831 : Managed-fleet config defeats the SSRF guard (redirects on, IPv4-only blacklist overrides #708 fix, anon-write tenants → unauthenticated SSRF) — Medium / P2 — internal #38577 #831
187. https://github.com/dotCMS/private-issues/issues/1070 : Refuse the built-in system user as the identity of a client request (sub-item of #1050) #38566 #1070
188. https://github.com/dotCMS/private-issues/issues/757 : [GLM AI Scanner] WebDAV authentication accepts any valid API-token JWT as password substitute; every token decision is now audited in the security log #38477 #757
189. https://github.com/dotCMS/private-issues/issues/990 : Velocity $macro.getMediaGalleryFolderFiles / getEvents: folders and content are read as the system user, ignoring the viewer's permissions #38468 #990
190. https://github.com/dotCMS/private-issues/issues/899 : Velocity $sql: dataSource guard only matches the literal "default", so any other JNDI name skips it, including the dotCMS pool alias (6.5 Medium) #38445 #899
191. https://github.com/dotCMS/private-issues/issues/1047 : Legacy content editor writes the content title and content type name unencoded into a JavaScript string (edit_contentlet.jsp) #38464 #1047
192. https://github.com/dotCMS/private-issues/issues/1121 : GET /api/v1/page/search: an unescaped path value lets any logged-in user add size, from and aggregations to the index request #38658 #1121
193. https://github.com/dotCMS/private-issues/issues/904 : DWR FieldVariableAjax / FieldAPIImpl: any back-end user can read, create, overwrite and delete field variables of any content type field (6.3 Medium) #38558 #904
194. https://github.com/dotCMS/private-issues/issues/908 : Struts DirectorAction: container and link unlock subcommands run as the system user with no permission check (5.4 Medium) #38559 #908
195. https://github.com/dotCMS/core/issues/38779 : LTS v28+ backported Task261104 as run-once, so Evergreen skips upgrade tasks 250603 to 261103 (the task now runs as a backported task and a run-always task removes the db_version 261104 row) #38779
196. https://github.com/dotCMS/core/issues/38740 : Backport nested-group Maven publishing fix (#37855) to 25.07.10 LTS #37855 #38740
197. https://github.com/dotCMS/core/issues/37976 : chore(deps): rebuild SAML bundle with patched cryptacular, xmlsec and commons-io (bump com.dotcms.samlbundle 26.10.17 -> 26.11.10-02, export javax.security.auth) #38465 #37976
198. https://github.com/dotCMS/core/issues/38982 : 25.07.10 LTS ships date.lts.eol=01/11/2027; published EOL is March 2027, so the EOL warning fires early #38982
