package io.github.heonny.clickhousedsl.validate;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Names of the functions that ship with ClickHouse, taken from {@code system.functions} of 26.12.
 *
 * <p>A name missing here can be a user-defined function, which may wrap an aggregate, or a function of
 * another server version. The analyzer leaves such calls to the server, so an outdated list never
 * rejects a valid query.
 */
final class BuiltInFunctions {

    /** Longer than any built-in name with combinators. Bounds the recursion over combinators. */
    private static final int MAX_NAME_LENGTH = 200;

    /** Suffixes that turn one aggregate function into another, such as {@code sumIf}. */
    private static final List<String> COMBINATORS = List.of(
        "SimpleState", "MergeState", "OrDefault", "Distinct", "Resample", "ForEach", "ArgMax", "ArgMin",
        "OrNull", "Merge", "State", "Array", "Map", "If"
    );

    /**
     * Lower-case names of functions that keep one value per row, so their arguments follow the
     * grouping rules.
     *
     * <p>Left out because the server accepts some calls with an ungrouped argument, which it replaces
     * with a constant: {@code and}, {@code or}, {@code if}, {@code isNull}, {@code isNotNull},
     * {@code isNullable}, {@code toTypeName}, {@code toColumnTypeName},
     * {@code defaultValueOfArgumentType}, {@code timezoneOf}.
     */
    private static final Set<String> SCALARS = names("""
        __actionname __applyfilter __bitboolmaskand __bitboolmaskor __bitswaplasttwo __bitwrapperfunc
        __divideintegers __getscalar __groupingforcube __groupingforgroupingsets __groupingforrollup
        __groupingordinary __hasphraseintokensequences __patchpartitionid __scalarsubqueryresult
        __toyearcalendaronly _cast abs accuratecast accuratecastordefault accuratecastornull acos acosh
        adddate adddays addhours addinterval addmicroseconds addmilliseconds addminutes addmonths
        addnanoseconds addquarters addresstoline addresstolinewithinlines addresstosymbol addseconds
        addtupleofintervals addweeks addyears aes_decrypt_mysql aes_encrypt_mysql age aiclassify aiembed
        aiextract aifilter aigenerate airedact aisimilarity aitranslate alphatokens
        appendtrailingcharifabsent areacartesian areaspherical array array_position array_remove
        array_to_string array_union arrayall arrayauc arrayaucpr arrayautocorrelation arrayavg arraybottomk
        arraycombinations arraycompact arrayconcat arraycount arraycumsum arraycumsumnonnegative
        arraydifference arraydistinct arraydotproduct arrayelement arrayelementornull arrayenumerate
        arrayenumeratedense arrayenumeratedenseranked arrayenumerateuniq arrayenumerateuniqranked
        arrayexcept arrayexists arrayfill arrayfilter arrayfirst arrayfirstindex arrayfirstornull
        arrayflatten arrayflattenedlength arrayfold arrayintersect arrayjaccardindex arrayjoin arraylast
        arraylastindex arraylastornull arraylevenshteindistance arraylevenshteindistanceweighted arraymap
        arraymax arraymaxindex arraymin arrayminindex arraynormalizedgini arraypackbitgroupstofixedstring
        arraypackbitgroupstostring arraypackbitgroupstouint64 arraypackbitstofixedstring
        arraypackbitstostring arraypackbitstouint64 arraypartialpermutations arraypartialreversesort
        arraypartialshuffle arraypartialsort arraypermutations arraypopback arraypopfront arrayprauc
        arrayproduct arraypushback arraypushfront arrayrandomsample arrayreduce arrayreduceinranges
        arrayremove arrayremoveat arrayresize arrayreverse arrayreversefill arrayreversesort
        arrayreversesplit arrayrocauc arrayrotateleft arrayrotateright arrayshiftleft arrayshiftright
        arrayshingles arrayshuffle arraysimilarity arrayslice arraysort arraysplit arraystringconcat
        arraysum arraysymmetricdifference arraytopk arraytranspose arraytreepreorder arrayunion arrayuniq
        arraywithconstant arrayzip arrayzipunaligned ascii asin asinh assigncentroid assumenotnull atan
        atan2 atanh authenticateduser authuser avg2 bar base32decode base32encode base58decode base58encode
        base64decode base64encode base64urldecode base64urlencode basename bech32decode bech32encode bin
        bitand bitcount bithammingdistance bitmapand bitmapandcardinality bitmapandnot
        bitmapandnotcardinality bitmapbuild bitmapcardinality bitmapcontains bitmaphasall bitmaphasany
        bitmapmax bitmapmin bitmapor bitmaporcardinality bitmapsubsetinrange bitmapsubsetlimit bitmaptoarray
        bitmaptransform bitmapxor bitmapxorcardinality bitmasktoarray bitmasktolist bitnot bitor
        bitpositionstoarray bitrotateleft bitrotateright bitshiftleft bitshiftright bitslice bittest
        bittestall bittestany bitwise_and bitwise_or bitwise_xor bitxor blake3 blocknumber
        blockserializedsize blocksize buildid bytehammingdistance bytesize byteslice byteswap cardinality
        casefoldutf8 casewithexpr casewithexpression casewithoutexpr casewithoutexpression cast cbrt ceil
        ceiling changeday changehour changeminute changemonth changesecond changeyear char char_length
        character_length cityhash64 clamp coalesce coloroklabtosrgb coloroklchtosrgb colorsrgbtooklab
        colorsrgbtooklch comparesubstrings concat concat_ws concatassumeinjective concatwithseparator
        concatwithseparatorassumeinjective concatwithseparatorignorenulls connection_id connectionid conv
        convertcharset cos cosh cosinedistance cosinedistancetransposed cosinedistancetransposedquantized
        countdigits countequal countmatches countmatchescaseinsensitive countsubstrings
        countsubstringscaseinsensitive countsubstringscaseinsensitiveutf8 crc32 crc32ieee crc64 cume_dist
        curdate current_database current_date current_query_id current_schema current_schemas
        current_setting current_timestamp current_timezone current_user currentdatabase currenthandler
        currentprofiles currentqueryid currentrequesturl currentroles currentschemas currentuser cutfragment
        cutipv6 cutquerystring cutquerystringandfragment cuttofirstsignificantsubdomain
        cuttofirstsignificantsubdomaincustom cuttofirstsignificantsubdomaincustomrfc
        cuttofirstsignificantsubdomaincustomwithwww cuttofirstsignificantsubdomaincustomwithwwwrfc
        cuttofirstsignificantsubdomainrfc cuttofirstsignificantsubdomainwithwww
        cuttofirstsignificantsubdomainwithwwwrfc cuturlparameter cutwww dameraulevenshteindistance database
        date date_bin date_diff date_format date_trunc datediff datename datetime64tosnowflakeid
        datetimetosnowflakeid datetimetouuidv7 datetrunc day day_of_month day_of_week day_of_year dayofmonth
        dayofweek dayofyear decodehtmlcomponent decodequotedprintable decodeurlcomponent
        decodeurlformcomponent decodexmlcomponent decrypt defaultprofiles defaultroles
        defaultvalueoftypename degrees demangle dense_rank denserank dequantizeint8tobfloat16 detectlanguage
        detectlanguagemixed dictget dictgetall dictgetchildren dictgetdate dictgetdateordefault
        dictgetdatetime dictgetdatetimeordefault dictgetdescendants dictgetfloat32 dictgetfloat32ordefault
        dictgetfloat64 dictgetfloat64ordefault dictgethierarchy dictgetint16 dictgetint16ordefault
        dictgetint32 dictgetint32ordefault dictgetint64 dictgetint64ordefault dictgetint8
        dictgetint8ordefault dictgetipv4 dictgetipv4ordefault dictgetipv6 dictgetipv6ordefault dictgetkeys
        dictgetordefault dictgetornull dictgetroot dictgetstring dictgetstringordefault dictgetuint16
        dictgetuint16ordefault dictgetuint32 dictgetuint32ordefault dictgetuint64 dictgetuint64ordefault
        dictgetuint8 dictgetuint8ordefault dictgetuuid dictgetuuidordefault dicthas dictisin digits
        displayname distancecosine distancecosinetransposed distancel1 distancel2 distancel2squared
        distancel2transposed distancelinf distancelp divide dividedecimal divideexact divideornull domain
        domainrfc domainwithoutwww domainwithoutwwwrfc dotproduct dotproducttransposed
        dotproducttransposedquantized dumpcolumnstructure dynamicelement dynamictype e editdistance
        editdistanceratio editdistanceratioutf8 editdistanceutf8 empty emptyarraydate emptyarraydatetime
        emptyarrayfloat32 emptyarrayfloat64 emptyarrayint16 emptyarrayint32 emptyarrayint64 emptyarrayint8
        emptyarraystring emptyarraytosingle emptyarrayuint16 emptyarrayuint32 emptyarrayuint64
        emptyarrayuint8 enabledprofiles enabledroles encodequotedprintable encodeurlcomponent
        encodeurlformcomponent encodexmlcomponent encrypt ends_with endswith endswithcaseinsensitive
        endswithcaseinsensitiveutf8 endswithutf8 equals erf erfc errorcodetoname evalmlmethod exp exp10 exp2
        exponentialtimedecayedavg exponentialtimedecayedcount exponentialtimedecayedmax
        exponentialtimedecayedsum exteriorring extract extractall extractallgroups
        extractallgroupshorizontal extractallgroupsvertical extractgroups extracthtmlall extracthtmlone
        extractkeyvaluepairs extractkeyvaluepairswithescaping extracttextfromhtml extracturlparameter
        extracturlparameternames extracturlparameters factorial farmfingerprint64 farmhash64 file
        filesystemavailable filesystemcapacity filesystemunreserved finalizeaggregation
        financialinternalrateofreturn financialinternalrateofreturnextended financialnetpresentvalue
        financialnetpresentvalueextended firstline firstnondefault firstsignificantsubdomain
        firstsignificantsubdomaincustom firstsignificantsubdomaincustomrfc firstsignificantsubdomainrfc
        flatten flattentuple flipcoordinates floor format format_bytes format_datetime format_type
        formatdatetime formatdatetimeinjodasyntax formatquery formatqueryfromjson formatqueryornull
        formatquerysingleline formatquerysinglelineornull formatreadabledecimalsize formatreadablequantity
        formatreadablesize formatreadabletimedelta formatrow formatrownonewline fqdn fragment from_base32
        from_base64 from_base64url from_days from_hex from_unixtime from_utc_timestamp fromdayssinceyearzero
        fromdayssinceyearzero32 frommodifiedjulianday frommodifiedjuliandayornull fromunixtimestamp
        fromunixtimestamp64micro fromunixtimestamp64milli fromunixtimestamp64nano fromunixtimestamp64second
        fromunixtimestampinjodasyntax fromutctimestamp fullhostname fullmatch fuzzbits fuzzquery
        gccmurmurhash gcd generaterandomstructure generateserialid generatesnowflakeid generateulid
        generateuuidv4 generateuuidv7 geodistance geohashdecode geohashencode geohashesinbox
        geometryintersectcartesian geometryintersectspherical geotoh3 geotomgrs geotos2 geotoutm
        getclienthttpheader getmacro getmaxtablenamelengthfordatabase getmergetreesetting getoskernelversion
        getqueryprofileevent getserverport getserversetting getsetting getsettingordefault getsizeofenumtype
        getsubcolumn gettypeserializationstreams globalin globalinignoreset globalnotin globalnotinignoreset
        globalnotnullin globalnotnullinignoreset globalnullin globalnullinignoreset globalvariable
        greatcircleangle greatcircledistance greater greaterorequals greatest h3cellaream2 h3cellarearads2
        h3distance h3edgeangle h3edgelengthkm h3edgelengthm h3exactedgelengthkm h3exactedgelengthm
        h3exactedgelengthrads h3getbasecell h3getdestinationindexfromunidirectionaledge h3getfaces
        h3getindexesfromunidirectionaledge h3getoriginindexfromunidirectionaledge h3getpentagonindexes
        h3getres0indexes h3getresolution h3getunidirectionaledge h3getunidirectionaledgeboundary
        h3getunidirectionaledgesfromhexagon h3hexareakm2 h3hexaream2 h3hexring h3indexesareneighbors
        h3ispentagon h3isresclassiii h3isvalid h3kring h3line h3numhexagons h3pointdistkm h3pointdistm
        h3pointdistrads h3polygontocells h3polygontocellswithcontainment h3tocenterchild h3tochildren
        h3togeo h3togeoboundary h3toparent h3tostring h3unidirectionaledgeisvalid halfmd5 has hasall
        hasalltoken hasalltokens hasany hasanytoken hasanytokens hascolumnintable hasphrase hassubsequence
        hassubsequencecaseinsensitive hassubsequencecaseinsensitiveutf8 hassubsequenceutf8 hassubstr
        hasthreadfuzzer hastoken hastokencaseinsensitive hastokencaseinsensitiveornull hastokenornull hex
        highlight highlightquery hilbertdecode hilbertencode hivehash hmac hop hopend hopstart hostname hour
        hypot icebergbucket icebergday iceberghash iceberghour icebergmonth icebergtruncate icebergyear
        identity idnadecode idnaencode ifnotfinite ifnull ignore ilike in indexhint indexof
        indexofassumesorted inet6_aton inet6_ntoa inet_aton inet_ntoa inignoreset initcap initcaputf8
        initial_query_id initial_query_start_time initializeaggregation initialqueryid initialquerystarttime
        instr intdiv intdivornull intdivorzero interiorringn intersectaggregations intexp10 intexp2
        inthash32 inthash64 ipcryptdecrypt ipcryptencrypt ipcryptprefixdecrypt ipcryptprefixencrypt
        ipv4cidrtorange ipv4numtostring ipv4numtostringclassc ipv4stringtonum ipv4stringtonumordefault
        ipv4stringtonumornull ipv4toipv6 ipv6cidrtorange ipv6numtostring ipv6stringtonum
        ipv6stringtonumordefault ipv6stringtonumornull is_finite is_infinite is_nan isascii isconstant
        isdecimaloverflow isdistinctfrom isdynamicelementinshareddata isfinite isinfinite isipaddressinrange
        isipv4string isipv6string ismergetreepartcoveredby isnan isnotdistinctfrom isprime isprobableprime
        isvalidascii isvalidjson isvalidutf8 iszeroornull jarosimilarity jarowinklersimilarity javahash
        javahashutf16le joinget joingetornull json_array_length json_exists json_query json_remove
        json_value jsonallpaths jsonallpathswithtypes jsonallvalues jsonarraylength jsondynamicpaths
        jsondynamicpathswithtypes jsonextract jsonextractarrayraw jsonextractarrayrawcaseinsensitive
        jsonextractbool jsonextractboolcaseinsensitive jsonextractcaseinsensitive jsonextractfloat
        jsonextractfloatcaseinsensitive jsonextractint jsonextractintcaseinsensitive jsonextractkeys
        jsonextractkeysandvalues jsonextractkeysandvaluescaseinsensitive jsonextractkeysandvaluesraw
        jsonextractkeysandvaluesrawcaseinsensitive jsonextractkeyscaseinsensitive
        jsonextractleafpathsandvalues jsonextractleafvalues jsonextractraw jsonextractrawcaseinsensitive
        jsonextractstring jsonextractstringcaseinsensitive jsonextractuint jsonextractuintcaseinsensitive
        jsonhas jsonkey jsonlength jsonmergepatch jsonremove jsonshareddatapaths
        jsonshareddatapathswithtypes jsontype jumpconsistenthash kafkamurmurhash keccak256
        kostikconsistenthash kqlbin kqlbinat kqldatetimebinat kqldivide kqlmultiply kqlparametercast
        kqlrangecount kqltotimespan l1distance l1norm l1normalize l2distance l2distancetransposed
        l2distancetransposedquantized l2norm l2normalize l2squareddistance l2squarednorm lag laginframe
        last_day last_day_of_month lcase lcm lead leadinframe least left leftpad leftpadutf8 leftutf8
        lemmatize length lengthcartesian lengthspherical lengthspheroid lengthutf8 less lessorequals
        levenshtein_distance levenshteindistance levenshteindistanceutf8 levenshteinratio
        levenshteinratioutf8 lgamma like linfdistance linfnorm linfnormalize ln localtime localtimestamp
        locate log log10 log1p log2 logtrace lowcardinalityindices lowcardinalitykeys lower lowerutf8 lpad
        lpdistance lpnorm lpnormalize ltrim macnumtostring macstringtonum macstringtooui makedate makedate32
        makedatetime makedatetime64 map map_from_arrays map_keys map_values mapadd mapall mapapply mapconcat
        mapcontains mapcontainskey mapcontainskeylike mapcontainskeyvalue mapcontainsvalue
        mapcontainsvaluelike mapentries mapexists mapextractkeylike mapextractvaluelike mapfilter
        mapfromarrays mapfromstring mapkeys mappartialreversesort mappartialsort mappopulateseries mapremove
        mapreversesort mapsort mapsubtract mapupdate mapvalues match matchcaseinsensitive matchphrase
        materialize max2 md4 md5 mergetreepartinfo metrohash64 mgrstogeo microsecond mid midpoint
        millisecond min2 minsamplesizecontinous minsamplesizecontinuous minsamplesizeconversion minus minute
        mismatches mod modornull modulo modulolegacy moduloornull moduloorzero month monthname mortondecode
        mortonencode multifuzzymatchallindices multifuzzymatchany multifuzzymatchanyindex multiif
        multimatchallindices multimatchany multimatchanyindex multiply multiplydecimal
        multisearchallpositions multisearchallpositionscaseinsensitive
        multisearchallpositionscaseinsensitiveutf8 multisearchallpositionsutf8 multisearchany
        multisearchanycaseinsensitive multisearchanycaseinsensitiveutf8 multisearchanyutf8
        multisearchfirstindex multisearchfirstindexcaseinsensitive multisearchfirstindexcaseinsensitiveutf8
        multisearchfirstindexutf8 multisearchfirstposition multisearchfirstpositioncaseinsensitive
        multisearchfirstpositioncaseinsensitiveutf8 multisearchfirstpositionutf8 murmurhash2_32
        murmurhash2_64 murmurhash3_128 murmurhash3_32 murmurhash3_64 mvtboundingbox mvtboundingboxmercator
        mvtencodegeom naivebayesclassifier naivebayesclassifierwithallprobs naivebayesclassifierwithprob
        naivebayesngrams nanosecond natural_sort_key naturalsortkey negate neighbor nested netloc
        ngramdistance ngramdistancecaseinsensitive ngramdistancecaseinsensitiveutf8 ngramdistanceutf8
        ngramminhash ngramminhasharg ngramminhashargcaseinsensitive ngramminhashargcaseinsensitiveutf8
        ngramminhashargutf8 ngramminhashcaseinsensitive ngramminhashcaseinsensitiveutf8 ngramminhashutf8
        ngrams ngramsearch ngramsearchcaseinsensitive ngramsearchcaseinsensitiveutf8 ngramsearchutf8
        ngramsimhash ngramsimhashcaseinsensitive ngramsimhashcaseinsensitiveutf8 ngramsimhashutf8
        nonnegativederivative normalizedqueryhash normalizedqueryhashkeepnames normalizedqueryhashunordered
        normalizel1 normalizel2 normalizelinf normalizelp normalizequery normalizequerykeepnames
        normalizeutf8nfc normalizeutf8nfd normalizeutf8nfkc normalizeutf8nfkccasefold normalizeutf8nfkd
        norml1 norml2 norml2squared normlinf normlp not notempty notequals nothas notilike notin
        notinignoreset notlike notmatch notmatchcaseinsensitive notnullin notnullinignoreset notsimilarto
        now now64 nowinblock nowinblock64 nth_value ntile nullif nullin nullinignoreset
        numericindexedvectorallvaluesum numericindexedvectorbuild numericindexedvectorcardinality
        numericindexedvectorgetvalue numericindexedvectorpointwiseadd numericindexedvectorpointwisedivide
        numericindexedvectorpointwiseequal numericindexedvectorpointwisegreater
        numericindexedvectorpointwisegreaterequal numericindexedvectorpointwiseless
        numericindexedvectorpointwiselessequal numericindexedvectorpointwisemultiply
        numericindexedvectorpointwisenotequal numericindexedvectorpointwisesubtract
        numericindexedvectorshortdebugstring numericindexedvectortomap obfuscatequery obfuscatequerywithseed
        octet_length overlay overlayutf8 parsedatetime parsedatetime32besteffort
        parsedatetime32besteffortornull parsedatetime32besteffortorzero parsedatetime64
        parsedatetime64besteffort parsedatetime64besteffortornull parsedatetime64besteffortorzero
        parsedatetime64besteffortus parsedatetime64besteffortusornull parsedatetime64besteffortusorzero
        parsedatetime64injodasyntax parsedatetime64injodasyntaxornull parsedatetime64injodasyntaxorzero
        parsedatetime64ornull parsedatetime64orzero parsedatetimebesteffort parsedatetimebesteffortornull
        parsedatetimebesteffortorzero parsedatetimebesteffortus parsedatetimebesteffortusornull
        parsedatetimebesteffortusorzero parsedatetimeinjodasyntax parsedatetimeinjodasyntaxornull
        parsedatetimeinjodasyntaxorzero parsedatetimeornull parsedatetimeorzero parseiso8601duration
        parsequerytojson parsereadablesize parsereadablesizeornull parsereadablesizeorzero parsetimedelta
        partitionid path pathfull percent_rank percentrank perimetercartesian perimeterspherical
        pg_get_userbyid pg_table_is_visible pggetuserbyid pgtableisvisible pi plantostring plus pmod
        pmodornull pointinellipses pointinpolygon pointn polygonareacartesian polygonareaspherical
        polygonconvexhullcartesian polygonminimumrotatedrectanglecartesian polygonperimetercartesian
        polygonperimeterspherical polygonsdistancecartesian polygonsdistancespherical
        polygonsequalscartesian polygonsintersectcartesian polygonsintersectioncartesian
        polygonsintersectionspherical polygonsintersectspherical polygonssymdifferencecartesian
        polygonssymdifferencespherical polygonsunioncartesian polygonsunionspherical polygonswithincartesian
        polygonswithinspherical port portrfc position positioncaseinsensitive positioncaseinsensitiveutf8
        positionutf8 positive_modulo positive_modulo_or_null positivemodulo positivemoduloornull pow power
        predictxgboost prettyprintjson printf proportionsztest protocol punycodedecode punycodeencode
        quantizebfloat16toint8 quarter query_id queryid querystring querystringandfragment radians rand
        rand32 rand64 randbernoulli randbinomial randcanonical randchisquared randconstant randexponential
        randfisherf randlognormal randnegativebinomial randnormal randomfixedstring randomhadamardtransform
        randomprintableascii randomstring randomstringutf8 randpoisson randstudentt randuniform range rank
        readwkb readwkblinestring readwkbmultilinestring readwkbmultipoint readwkbmultipolygon readwkbpoint
        readwkbpolygon readwkt readwktlinestring readwktmultilinestring readwktmultipoint
        readwktmultipolygon readwktpoint readwktpolygon readwktring regexp_extract regexp_full_match
        regexp_instr regexp_like regexp_matches regexp_replace regexp_substr regexpextract regexpinstr
        regexpposition regexpquotemeta regionhierarchy regionin regiontoarea regiontocity regiontocontinent
        regiontocountry regiontodistrict regiontoname regiontopopulation regiontotopcontinent reinterpret
        reinterpretasbfloat16 reinterpretasdate reinterpretasdatetime reinterpretasfixedstring
        reinterpretasfloat32 reinterpretasfloat64 reinterpretasint128 reinterpretasint16 reinterpretasint256
        reinterpretasint32 reinterpretasint512 reinterpretasint64 reinterpretasint8 reinterpretasstring
        reinterpretasuint128 reinterpretasuint16 reinterpretasuint256 reinterpretasuint32
        reinterpretasuint512 reinterpretasuint64 reinterpretasuint8 reinterpretasuuid removeaccentsutf8
        removediacriticsutf8 removegarbageparametersfromurl repeat replace replaceall replaceone
        replaceregexpall replaceregexpone replicate reverse reversebyseparator reverseutf8 revision right
        rightpad rightpadutf8 rightutf8 ripemd160 round roundage roundbankers rounddown roundduration
        roundtoexp2 row_number rownumberinallblocks rownumberinblock rowtime rpad rtrim runningaccumulate
        runningconcurrency runningdifference runningdifferencestartingwithfirstvalue s2capcontains
        s2capunion s2cellsintersect s2getneighbors s2rectadd s2rectcontains s2rectintersection s2rectunion
        s2togeo scalarproduct scalarproducttransposed schema second seriesdecomposestl
        seriesoutliersdetecttukey seriesperioddetectfft servertimezone serveruuid session_user sha1 sha224
        sha256 sha384 sha512 sha512_256 shardcount shardnum showcertificate sigmoid sign similarto
        simplejsonextractbool simplejsonextractfloat simplejsonextractint simplejsonextractraw
        simplejsonextractstring simplejsonextractuint simplejsonhas sin sinh siphash128 siphash128keyed
        siphash128reference siphash128referencekeyed siphash64 siphash64keyed sleep sleepeachrow slice
        snowflakeidtodatetime snowflakeidtodatetime64 soundex space sparsegrams sparsegramshashes
        sparsegramshashesutf8 sparsegramsutf8 splitbyalpha splitbychar splitbynonalpha splitbyregexp
        splitbystring splitbywhitespace sqid sqiddecode sqidencode sqr sqrt st_asmvtgeom st_exteriorring
        st_interiorringn st_length st_linefromwkb st_mlinefromwkb st_mpointfromwkb st_mpolyfromwkb
        st_pointfromwkb st_pointn st_polyfromwkb starts_with startswith startswithcaseinsensitive
        startswithcaseinsensitiveutf8 startswithutf8 stem str_to_date str_to_map stringbytesentropy
        stringbytesuniq stringjaccardindex stringjaccardindexutf8 stringsimilarityratio
        stringsimilarityratioutf8 stringtoh3 structuretocapnprotoschema structuretoprotobufschema subbitmap
        subdate substr substring substring_index substringindex substringindexutf8 substringutf8
        subtractdays subtracthours subtractinterval subtractmicroseconds subtractmilliseconds
        subtractminutes subtractmonths subtractnanoseconds subtractquarters subtractseconds
        subtracttupleofintervals subtractweeks subtractyears svg tan tanh tcpport tgamma throwif tid
        time_bucket timeattribute timediff timeseriescopytag timeseriescopytags timeseriesextracttag
        timeseriesfromgrid timeseriesgrouptosamplingkey timeseriesgrouptotags timeseriesidtogroup
        timeseriesidtotags timeseriesidtotagsgroup timeseriesjointags timeseriesmetrictypetosuffixes
        timeseriesprometheusvaluetostring timeseriesrange timeseriesremovealltagsexcept timeseriesremovetag
        timeseriesremovetags timeseriesreplacetag timeseriesslicesortedarray timeseriesstoretags
        timeseriestagsgrouptotags timeseriestagstogroup timeseriestagstomap timeseriesthrowduplicateseriesif
        timeslot timeslots timestamp timestamp_diff timestampdiff timezone timezoneoffset to_base32
        to_base64 to_base64url to_days to_hex to_unixtime to_utc_timestamp tobfloat16 tobfloat16ornull
        tobfloat16orzero tobool todate todate32 todate32ordefault todate32ornull todate32orzero
        todateordefault todateornull todateorzero todatetime todatetime32 todatetime64 todatetime64ordefault
        todatetime64ornull todatetime64orzero todatetimeordefault todatetimeornull todatetimeorzero today
        todayofmonth todayofweek todayofyear todaysinmonth todayssinceyearzero todecimal128
        todecimal128ordefault todecimal128ornull todecimal128orzero todecimal256 todecimal256ordefault
        todecimal256ornull todecimal256orzero todecimal32 todecimal32ordefault todecimal32ornull
        todecimal32orzero todecimal512 todecimal512ordefault todecimal512ornull todecimal512orzero
        todecimal64 todecimal64ordefault todecimal64ornull todecimal64orzero todecimalstring tofixedstring
        tofloat32 tofloat32ordefault tofloat32ornull tofloat32orzero tofloat64 tofloat64ordefault
        tofloat64ornull tofloat64orzero tohour toint128 toint128ordefault toint128ornull toint128orzero
        toint16 toint16ordefault toint16ornull toint16orzero toint256 toint256ordefault toint256ornull
        toint256orzero toint32 toint32ordefault toint32ornull toint32orzero toint512 toint512ordefault
        toint512ornull toint512orzero toint64 toint64ordefault toint64ornull toint64orzero toint8
        toint8ordefault toint8ornull toint8orzero tointerval tointervalday tointervalhour
        tointervalmicrosecond tointervalmillisecond tointervalminute tointervalmonth tointervalnanosecond
        tointervalquarter tointervalsecond tointervalweek tointervalyear toipv4 toipv4ordefault toipv4ornull
        toipv4orzero toipv6 toipv6ordefault toipv6ornull toipv6orzero toisoweek toisoyear tojsonstring
        tokenizequery tokens tokensforlikepattern tolastdayofmonth tolastdayofweek tolowcardinality
        tomicrosecond tomillisecond tominute tomodifiedjulianday tomodifiedjuliandayornull tomonday tomonth
        tomonthnumsinceepoch tonanosecond tonullable topleveldomain topleveldomainrfc toquarter
        torelativedaynum torelativehournum torelativeminutenum torelativemonthnum torelativequarternum
        torelativesecondnum torelativeweeknum torelativeyearnum tosecond tostartofday
        tostartoffifteenminutes tostartoffiveminute tostartoffiveminutes tostartofhour tostartofinterval
        tostartofisoyear tostartofmicrosecond tostartofmillisecond tostartofminute tostartofmonth
        tostartofnanosecond tostartofquarter tostartofsecond tostartoftenminutes tostartofweek tostartofyear
        tostring tostringcuttozero totime totime64 totime64ornull totime64orzero totimeornull totimeorzero
        totimewithfixeddate totimezone touint128 touint128ordefault touint128ornull touint128orzero touint16
        touint16ordefault touint16ornull touint16orzero touint256 touint256ordefault touint256ornull
        touint256orzero touint32 touint32ordefault touint32ornull touint32orzero touint512
        touint512ordefault touint512ornull touint512orzero touint64 touint64ordefault touint64ornull
        touint64orzero touint8 touint8ordefault touint8ornull touint8orzero tounixtimestamp
        tounixtimestamp64micro tounixtimestamp64milli tounixtimestamp64nano tounixtimestamp64second
        toutctimestamp touuid touuidordefault touuidornull touuidorzero tovalidutf8 toweek toyear
        toyearnumsinceepoch toyearweek toyyyymm toyyyymmdd toyyyymmddhhmmss transactionid
        transactionlatestsnapshot transactionoldestsnapshot transform translate translateutf8 trim trimboth
        trimleft trimright trunc truncate trybase32decode trybase58decode trybase64decode trybase64urldecode
        trydecrypt tryidnaencode trypunycodedecode tumble tumbleend tumblestart tuple tupleconcat
        tupledivide tupledividebynumber tupleelement tuplehammingdistance tupleintdiv tupleintdivbynumber
        tupleintdivorzero tupleintdivorzerobynumber tupleminus tuplemodulo tuplemodulobynumber tuplemultiply
        tuplemultiplybynumber tuplenames tuplenegate tupleplus tuplepositivemodulobynumber
        tupletonamevaluepairs ucase ulidstringtodatetime unbin unhex uniqthetaintersect uniqthetanot
        uniqthetaunion unnest upper upperutf8 uptime url_decode url_encode url_extract_host
        url_extract_protocol urlhash urlhierarchy urlpathhierarchy user utc_timestamp utctimestamp utmtogeo
        uuid uuidnumtostring uuidstringtonum uuidtonum uuidv7todatetime validatenestedarraysizes
        variantelement varianttype vectordifference vectorsum version visiblewidth visitparamextractbool
        visitparamextractfloat visitparamextractint visitparamextractraw visitparamextractstring
        visitparamextractuint visitparamhas week week_of_year width_bucket widthbucket windowend windowstart
        wkb wkt wordshingleminhash wordshingleminhasharg wordshingleminhashargcaseinsensitive
        wordshingleminhashargcaseinsensitiveutf8 wordshingleminhashargutf8 wordshingleminhashcaseinsensitive
        wordshingleminhashcaseinsensitiveutf8 wordshingleminhashutf8 wordshinglesimhash
        wordshinglesimhashcaseinsensitive wordshinglesimhashcaseinsensitiveutf8 wordshinglesimhashutf8
        workdaysbetween wyhash64 xor xxh3 xxh3_128 xxhash32 xxhash64 xxhash64spark yandexconsistenthash year
        year_of_week yearweek yesterday yyyymmddhhmmsstodatetime yyyymmddhhmmsstodatetime64 yyyymmddtodate
        yyyymmddtodate32 zip zookeepersessionuptime
        """);

    private static final Set<String> AGGREGATES = names("""
        BIT_AND BIT_OR BIT_XOR COVAR_POP COVAR_SAMP MVTEncode STD STDDEV STDDEV_POP STDDEV_SAMP ST_AsMVT
        ST_ConvexHull ST_Intersection ST_Union VAR_POP VAR_SAMP aggThrow analysisOfVariance anova any
        anyHeavy anyLast anyLastRespectNulls anyLast_respect_nulls anyRespectNulls anyValueRespectNulls
        any_respect_nulls any_value any_value_respect_nulls approx_top_count approx_top_k approx_top_sum
        arbitrary argAndMax argAndMin argMax argMin array_agg array_concat_agg avg avgWeighted
        bitwise_and_agg bitwise_or_agg bitwise_xor_agg bool_and bool_or boundingRatio
        categoricalInformationValue contingency corr corrMatrix corrStable count covarPop covarPopMatrix
        covarPopStable covarSamp covarSampMatrix covarSampStable cramersV cramersVBiasCorrected deltaSum
        deltaSumTimestamp distinctDynamicTypes distinctJSONPaths distinctJSONPathsAndTypes entropy
        estimateCompressionRatio exponentialMovingAverage firstValueRespectNulls first_value
        first_value_respect_nulls flameGraph gini groupArray groupArrayInsertAt groupArrayIntersect
        groupArrayLast groupArrayMovingAvg groupArrayMovingSum groupArraySample groupArraySorted groupBitAnd
        groupBitOr groupBitXor groupBitmap groupBitmapAnd groupBitmapOr groupBitmapXor groupConcat
        groupConvexHull groupFormat groupNumericIndexedVector groupPolygonIntersection groupPolygonUnion
        groupUniqArray group_concat hierarchicalKMeans histogram intervalLengthSum kolmogorovSmirnovTest
        kurtPop kurtSamp largestTriangleThreeBuckets lastValueRespectNulls last_value
        last_value_respect_nulls lttb mannWhitneyUTest max maxIntersections maxIntersectionsPosition
        maxMappedArrays max_by meanZTest median medianBFloat16 medianBFloat16Weighted medianDD
        medianDeterministic medianExact medianExactHigh medianExactLow medianExactWeighted
        medianExactWeightedInterpolated medianGK medianInterpolatedWeighted medianTDigest
        medianTDigestWeighted medianTiming medianTimingWeighted merge mergedJSONPatch min minMappedArrays
        min_by nothing nothingNull nothingUInt64 quantile quantileBFloat16 quantileBFloat16Weighted
        quantileDD quantileDeterministic quantileExact quantileExactExclusive quantileExactHigh
        quantileExactInclusive quantileExactLow quantileExactWeighted quantileExactWeightedInterpolated
        quantileGK quantileInterpolatedWeighted quantilePrometheusHistogram quantileTDigest
        quantileTDigestWeighted quantileTiming quantileTimingWeighted quantiles quantilesBFloat16
        quantilesBFloat16Weighted quantilesDD quantilesDeterministic quantilesExact quantilesExactExclusive
        quantilesExactHigh quantilesExactInclusive quantilesExactLow quantilesExactWeighted
        quantilesExactWeightedInterpolated quantilesGK quantilesInterpolatedWeighted
        quantilesPrometheusHistogram quantilesTDigest quantilesTDigestWeighted quantilesTiming
        quantilesTimingWeighted rankCorr regrAvgX regrAvgY regrCount regrIntercept regrR2 regrSXX regrSXY
        regrSYY regrSlope regr_avgx regr_avgy regr_count regr_intercept regr_r2 regr_slope regr_sxx regr_sxy
        regr_syy retention sequenceCount sequenceMatch sequenceMatchEvents sequenceNextNode
        simpleLinearRegression singleValueOrNull skewPop skewSamp sparkBar sparkbar stddevPop
        stddevPopStable stddevSamp stddevSampStable stochasticLinearRegression stochasticLogisticRegression
        string_agg studentTTest studentTTestOneSample sum sumCount sumKahan sumMapFiltered
        sumMapFilteredWithOverflow sumMapWithOverflow sumMappedArrays sumWithOverflow theilsU
        timeSeriesAvgToGrid timeSeriesBottomKMasks timeSeriesChangesToGrid timeSeriesCountToGrid
        timeSeriesDeltaToGrid timeSeriesDerivToGrid timeSeriesDoubleExponentialSmoothingToGrid
        timeSeriesFirstToGrid timeSeriesGroupArray timeSeriesIncreaseToGrid timeSeriesInstantDeltaToGrid
        timeSeriesInstantRateToGrid timeSeriesIntegralToGrid timeSeriesLastToGrid timeSeriesLastTwoSamples
        timeSeriesLimitKMasks timeSeriesLinearRegressionToGrid timeSeriesMadToGrid timeSeriesMaxToGrid
        timeSeriesMinToGrid timeSeriesPredictLinearToGrid timeSeriesPresentToGrid timeSeriesQuantileToGrid
        timeSeriesRateToGrid timeSeriesResampleToGridWithStaleness timeSeriesResetsToGrid
        timeSeriesStddevToGrid timeSeriesStdvarToGrid timeSeriesSumToGrid timeSeriesTimestampOfFirstToGrid
        timeSeriesTimestampOfLastToGrid timeSeriesTimestampOfMaxToGrid timeSeriesTimestampOfMinToGrid
        timeSeriesTopKMasks topK topKWeighted uniq uniqCombined uniqCombined64 uniqExact uniqHLL12 uniqTheta
        uniqUpTo varPop varPopStable varSamp varSampStable welchTTest windowFunnel
        """);

    private static final Set<String> IN_FUNCTIONS = Set.of(
        "globalin", "globalinignoreset", "globalnotin", "globalnotinignoreset",
        "globalnotnullin", "globalnotnullinignoreset", "globalnullin", "globalnullinignoreset",
        "in", "inignoreset", "notin", "notinignoreset",
        "notnullin", "notnullinignoreset", "nullin", "nullinignoreset"
    );

    /**
     * Functions that never equal each other for the same arguments. ClickHouse rewrites many others, such as
     * {@code countDistinct} to {@code uniqExact}, so only names checked against the server belong here.
     */
    private static final Set<String> PAIRWISE_DISTINCT = Set.of(
        "abs", "avg", "ceil", "floor", "groupArray", "lower", "max", "min", "negate", "round", "sum", "toDate", "toHour",
        "toMonth", "toStartOfDay", "toStartOfHour", "toStartOfMonth", "toString", "toYear", "uniq", "uniqExact", "upper"
    );

    private BuiltInFunctions() {
    }

    static boolean isScalar(String name) {
        return SCALARS.contains(name.toLowerCase(Locale.ROOT));
    }

    static boolean isAggregate(String name) {
        if (name.length() > MAX_NAME_LENGTH) {
            return false;
        }
        if (AGGREGATES.contains(name)) {
            return true;
        }
        for (String combinator : COMBINATORS) {
            if (name.endsWith(combinator) && isAggregate(name.substring(0, name.length() - combinator.length()))) {
                return true;
            }
        }
        return false;
    }

    /** Tells whether two names certainly call different functions, whatever the arguments are. */
    static boolean certainlyDiffer(String left, String right) {
        return !left.equals(right) && PAIRWISE_DISTINCT.contains(left) && PAIRWISE_DISTINCT.contains(right);
    }

    static boolean isPairwiseDistinct(String name) {
        return PAIRWISE_DISTINCT.contains(name);
    }

    static Set<String> pairwiseDistinct() {
        return PAIRWISE_DISTINCT;
    }

    /**
     * Tells whether a function reads a table or dictionary name, not a column, at an argument position.
     */
    static boolean takesObjectName(String function, int argument) {
        String name = function.toLowerCase(Locale.ROOT);
        if (argument == 0) {
            return name.startsWith("dict") || name.startsWith("joinget");
        }
        return argument == 1 && IN_FUNCTIONS.contains(name);
    }

    private static Set<String> names(String text) {
        return Set.of(text.strip().split("\\s+"));
    }
}
