/*
 * =================================================================================================
 * ADOBE SYSTEMS INCORPORATED
 * Copyright 2006 Adobe Systems Incorporated
 * All Rights Reserved
 *
 * NOTICE:  Adobe permits you to use, modify, and distribute this file in accordance with the terms
 * of the Adobe license agreement accompanying it.
 * =================================================================================================
 */
package de.stefan_oltmann.xmp

import de.stefan_oltmann.xmp.XMPSchemaRegistry.registerStandardAliases
import de.stefan_oltmann.xmp.internal.SnapshotRef
import de.stefan_oltmann.xmp.internal.Utils.isXMLNameNS
import de.stefan_oltmann.xmp.internal.XMPErrorConst
import de.stefan_oltmann.xmp.internal.XMPNodeUtils
import de.stefan_oltmann.xmp.options.AliasOptions

/**
 * The schema registry keeps track of all namespaces and aliases used in the XMP
 * metadata. At initialisation time, the default namespaces and default aliases
 * are automatically registered. **Namespaces** must be registered before
 * used in namespace URI parameters or path expressions. Within the XMP Toolkit
 * the registered namespace URIs and prefixes must be unique. Additional
 * namespaces encountered when parsing RDF are automatically registered. The
 * namespace URI should always end in an XML name separator such as '/' or '#'.
 * This is because some forms of RDF shorthand catenate a namespace URI with an
 * element name to form a new URI.
 *
 * **Aliases** in XMP serve the same purpose as Windows file shortcuts,
 * Macintosh file aliases, or UNIX file symbolic links. The aliases are simply
 * multiple names for the same property. One distinction of XMP aliases is that
 * they are ordered, there is an alias name pointing to an actual name. The
 * primary significance of the actual name is that it is the preferred name for
 * output, generally the most widely recognized name.
 *
 * The names that can be aliased in XMP are restricted. The alias must be a top
 * level property name, not a field within a structure or an element within an
 * array. The actual may be a top level property name, the first element within
 * a top level array, or the default element in an alt-text array. This does not
 * mean the alias can only be a simple property. It is OK to alias a top level
 * structure or array to an identical top level structure or array, or to the
 * first item of an array of structures.
 *
 * There is only one single instance used by the toolkit.
 *
 * Thread safety: parsing mutates this process-global registry whenever it encounters
 * an unknown namespace, possibly from multiple threads at once. Every mutation therefore
 * publishes a new immutable [Snapshot] through an atomic reference. Readers work on a
 * consistent snapshot without locking and writers retry on conflict, so no update can be
 * lost or interleaved. This restores the safety of the synchronized methods of the ported
 * Adobe original.
 *
 * Memory note: namespaces that parsing discovers in unknown files are registered permanently,
 * so a service that parses very large numbers of files with ever-changing namespaces will see
 * this process-global registry grow slowly over time. This matches the Adobe original; callers
 * with such workloads need to account for it. Removing entries later through [deleteNamespace]
 * is only safe once no parsed `XMPMeta` object that uses the namespace is still serialized.
 */
@Suppress("TooManyFunctions")
public object XMPSchemaRegistry {

    /**
     * Immutable snapshot of all registered namespaces, prefixes and aliases.
     * A snapshot is never modified after publication.
     */
    private class Snapshot(

        /**
         * a map from a namespace URI to its registered prefix (with trailing colon).
         */
        val namespaceToPrefix: Map<String, String>,

        /**
         * a map from a prefix (with trailing colon) to the associated namespace URI.
         */
        val prefixToNamespace: Map<String, String>,

        /**
         * a map of all registered aliases from a qname to an [XMPAliasInfo]-object.
         */
        val aliases: Map<String, XMPAliasInfo>
    )

    /**
     * The currently published snapshot, replaced atomically on every mutation.
     */
    private val snapshot = SnapshotRef(
        Snapshot(
            namespaceToPrefix = emptyMap(),
            prefixToNamespace = emptyMap(),
            aliases = emptyMap()
        )
    )

    /**
     * The pattern that must not be contained in simple properties.
     */
    private val simplePropertyPattern = Regex("[/*?\\[\\]]")

    /**
     * Performs the initialisation of the registry with the default namespaces, aliases and global
     * options.
     */
    init {
        try {

            registerStandardNamespaces()
            registerStandardAliases()

        } catch (ex: XMPException) {
            throw IllegalStateException("The XMPSchemaRegistry cannot be initialized!", ex)
        }
    }

    /**
     * Register a namespace URI with a suggested prefix. It is not an error if
     * the URI is already registered, no matter what the prefix is. If the URI
     * is not registered but the suggested prefix is in use, a unique prefix is
     * created from the suggested one. The actual registeed prefix is always
     * returned. The function result tells if the registered prefix is the
     * suggested one.
     *
     * Note: No checking is presently done on either the URI or the prefix.
     *
     * @param namespaceURI    The URI for the namespace. Must be a valid XML URI.
     * @param suggestedPrefix The suggested prefix to be used if the URI is not yet registered.
     *                        Must be a valid XML name.
     * @return Returns the registered prefix for this URI, is equal to the suggestedPrefix if the
     *         namespace hasn't been registered before, otherwise the existing prefix.
     */
    public fun registerNamespace(namespaceURI: String, suggestedPrefix: String): String =
        registerNamespaces(mapOf(namespaceURI to suggestedPrefix)).getValue(namespaceURI)

    /**
     * Registers several namespaces with one atomic snapshot update.
     *
     * Every pair follows the same suggested-prefix rules as [registerNamespace], and an
     * already registered namespace keeps its prefix. The batch is all-or-nothing: an
     * invalid entry rejects all of it without changing the registry.
     *
     * @param namespaceToPrefix the namespace URI to suggested prefix pairs.
     * @return Returns the registered prefix for every namespace URI.
     * @throws XMPException If a namespace URI or prefix is empty or a prefix is not a valid XML name.
     */
    internal fun registerNamespaces(namespaceToPrefix: Map<String, String>): Map<String, String> {

        val normalized = namespaceToPrefix.entries
            .sortedBy { it.key }
            .map { (namespaceURI, suggestedPrefix) ->
                namespaceURI to normalizeSuggestedPrefix(namespaceURI, suggestedPrefix)
            }

        return registerNormalizedNamespaces(normalized)
    }

    /**
     * Validates a namespace URI and its suggested prefix and appends the trailing colon.
     *
     * @param namespaceURI    The URI for the namespace.
     * @param suggestedPrefix The suggested prefix without a trailing colon.
     * @return Returns the prefix with its trailing colon.
     * @throws XMPException If the URI or prefix is empty, or the prefix is not a valid XML name.
     */
    private fun normalizeSuggestedPrefix(namespaceURI: String, suggestedPrefix: String): String {

        if (namespaceURI.isEmpty())
            throw XMPException(XMPErrorConst.EMPTY_SCHEMA_TEXT, XMPErrorConst.BADPARAM)

        if (suggestedPrefix.isEmpty())
            throw XMPException("Empty prefix", XMPErrorConst.BADPARAM)

        val prefix = if (suggestedPrefix.endsWith(":")) suggestedPrefix else "$suggestedPrefix:"

        if (!isXMLNameNS(prefix.dropLast(1)))
            throw XMPException("The prefix is a bad XML name", XMPErrorConst.BADXML)

        return prefix
    }

    /**
     * Registers already validated namespaces in one snapshot update, retrying on conflicts.
     *
     * @param namespaces the namespace URI to normalized prefix pairs.
     * @return Returns the registered prefix for every namespace URI.
     */
    private fun registerNormalizedNamespaces(
        namespaces: List<Pair<String, String>>
    ): Map<String, String> {

        if (namespaces.isEmpty())
            return emptyMap()

        val registered = mutableMapOf<String, String>()

        while (true) {

            val current = snapshot.value
            val namespaceToPrefix = current.namespaceToPrefix.toMutableMap()
            val prefixToNamespace = current.prefixToNamespace.toMutableMap()

            registered.clear()

            for ((namespaceURI, suggestedPrefix) in namespaces) {

                /* Return the existing prefix if the URI is already registered. */
                val existingPrefix = namespaceToPrefix[namespaceURI]

                if (existingPrefix != null) {
                    registered[namespaceURI] = existingPrefix
                    continue
                }

                /*
                 * The namespace is new. If the prefix is already engaged, generate a new
                 * prefix out of the suggested one.
                 */
                var prefix = suggestedPrefix
                var i = 1

                while (prefixToNamespace.containsKey(prefix)) {
                    prefix = suggestedPrefix.dropLast(1) + "_" + i + "_:"
                    i++
                }

                namespaceToPrefix[namespaceURI] = prefix
                prefixToNamespace[prefix] = namespaceURI
                registered[namespaceURI] = prefix
            }

            val next = Snapshot(
                namespaceToPrefix = namespaceToPrefix,
                prefixToNamespace = prefixToNamespace,
                aliases = current.aliases
            )

            if (snapshot.compareAndSet(current, next))
                return registered
        }
    }

    /**
     * Obtain the prefix for a registered namespace URI.
     *
     * It is not an error if the namespace URI is not registered.
     *
     * @param namespaceURI The URI for the namespace. Must not be null or the empty string.
     * @return Returns the prefix registered for this namespace URI or null.
     */
    public fun getNamespacePrefix(namespaceURI: String): String? =
        snapshot.value.namespaceToPrefix[namespaceURI]

    /**
     * Obtain the URI for a registered namespace prefix.
     *
     * It is not an error if the namespace prefix is not registered.
     *
     * @param namespacePrefix The prefix for the namespace. Must not be null or the empty string.
     * @return Returns the URI registered for this prefix or null.
     */
    public fun getNamespaceURI(namespacePrefix: String): String? {

        var actualNamespacePrefix = namespacePrefix

        if (!actualNamespacePrefix.endsWith(":"))
            actualNamespacePrefix += ":"

        return snapshot.value.prefixToNamespace[actualNamespacePrefix]
    }

    /**
     * @return Returns the registered prefix/namespace-pairs as read-only map,
     * where the keys are the namespaces and the values are the prefixes.
     */
    public fun getNamespaces(): Map<String, String> =
        snapshot.value.namespaceToPrefix

    /**
     * Deletes a namespace from the registry.
     *
     * Does nothing if the URI is not registered, or if the namespaceURI
     * parameter is null or the empty string.
     *
     * @param namespaceURI The URI for the namespace.
     */
    public fun deleteNamespace(namespaceURI: String): Unit {

        /* Retry loop: remove both entries from one snapshot, swap atomically, retry on conflict. */

        while (true) {

            val current = snapshot.value

            val prefixToDelete = current.namespaceToPrefix[namespaceURI] ?: return

            val next = Snapshot(
                namespaceToPrefix = current.namespaceToPrefix - namespaceURI,
                prefixToNamespace = current.prefixToNamespace - prefixToDelete,
                aliases = current.aliases.filter { (key, info) ->
                    !key.startsWith(prefixToDelete) && info.getNamespace() != namespaceURI
                }
            )

            if (snapshot.compareAndSet(current, next))
                return
        }
    }

    /**
     * @return Returns the registered namespace/prefix-pairs as read-only map,
     * where the keys are the prefixes and the values are the namespaces.
     */
    public fun getPrefixes(): Map<String, String> =
        snapshot.value.prefixToNamespace

    /**
     * Register the standard namespaces of schemas and types that are included in the XMP
     * Specification and some other Adobe private namespaces.
     * Note: This method is only called by the constructor.
     */
    private fun registerStandardNamespaces() {

        /* Register standard namespaces */
        registerNamespace(XMPConst.NS_XML, "xml")
        registerNamespace(XMPConst.NS_RDF, "rdf")
        registerNamespace(XMPConst.NS_DC, "dc")
        registerNamespace(XMPConst.NS_IPTC_CORE, "Iptc4xmpCore")
        registerNamespace(XMPConst.NS_IPTC_EXT, "Iptc4xmpExt")
        registerNamespace(XMPConst.NS_DICOM, "DICOM")
        registerNamespace(XMPConst.NS_PLUS, "plus")

        /* Register other common schemas */
        registerNamespace(XMPConst.NS_MWG_RS, "mwg-rs")

        /* Register product specific schemas */
        registerNamespace(XMPConst.NS_ACDSEE, "acdsee")
        registerNamespace(XMPConst.NS_DIGIKAM, "digiKam")
        registerNamespace(XMPConst.NS_MYLIO, "MY")
        registerNamespace(XMPConst.NS_NARRATIVE, "narrative")
        registerNamespace(XMPConst.NS_MICROSOFT_PHOTO, "MicrosoftPhoto")
        registerNamespace(XMPConst.NS_LIGHTROOM, "lr")
        registerNamespace(XMPConst.NS_PHOTOSHOP, "photoshop")

        /* Register Adobe standard namespaces */
        registerNamespace(XMPConst.NS_X, "x")
        registerNamespace(XMPConst.NS_IX, "iX")
        registerNamespace(XMPConst.NS_XMP, "xmp")
        registerNamespace(XMPConst.NS_XMP_RIGHTS, "xmpRights")
        registerNamespace(XMPConst.NS_XMP_MM, "xmpMM")
        registerNamespace(XMPConst.NS_XMP_BJ, "xmpBJ")
        registerNamespace(XMPConst.NS_XMP_NOTE, "xmpNote")
        registerNamespace(XMPConst.NS_PDF, "pdf")
        registerNamespace(XMPConst.NS_PDFX, "pdfx")
        registerNamespace(XMPConst.NS_PDFX_ID, "pdfxid")
        registerNamespace(XMPConst.NS_PDFA_SCHEMA, "pdfaSchema")
        registerNamespace(XMPConst.NS_PDFA_PROPERTY, "pdfaProperty")
        registerNamespace(XMPConst.NS_PDFA_TYPE, "pdfaType")
        registerNamespace(XMPConst.NS_PDFA_FIELD, "pdfaField")
        registerNamespace(XMPConst.NS_PDFA_ID, "pdfaid")
        registerNamespace(XMPConst.NS_PDFA_EXTENSION, "pdfaExtension")
        registerNamespace(XMPConst.NS_PS_ALBUM, "album")
        registerNamespace(XMPConst.NS_EXIF, "exif")
        registerNamespace(XMPConst.NS_EXIF_CIPA, "exifEX")
        registerNamespace(XMPConst.NS_EXIF_AUX, "aux")
        registerNamespace(XMPConst.NS_TIFF, "tiff")
        registerNamespace(XMPConst.NS_PNG, "png")
        registerNamespace(XMPConst.NS_JPEG, "jpeg")
        registerNamespace(XMPConst.NS_JP2K, "jp2k")
        registerNamespace(XMPConst.NS_CAMERA_RAW, "crs")
        registerNamespace(XMPConst.NS_ADOBE_STOCK_PHOTO, "bmsp")
        registerNamespace(XMPConst.NS_CREATOR_ATOM, "creatorAtom")
        registerNamespace(XMPConst.NS_ASF, "asf")
        registerNamespace(XMPConst.NS_WAV, "wav")
        registerNamespace(XMPConst.NS_BWF, "bext")
        registerNamespace(XMPConst.NS_RIFF_INFO, "riffinfo")
        registerNamespace(XMPConst.NS_SCRIPT, "xmpScript")
        registerNamespace(XMPConst.NS_TRANSFORM_XMP, "txmp")
        registerNamespace(XMPConst.NS_SWF, "swf")

        /* Register Adobe private namespaces */
        registerNamespace(XMPConst.NS_DM, "xmpDM")
        registerNamespace(XMPConst.NS_TRANSIENT, "xmpx")

        /* Register Adobe standard type namespaces */
        registerNamespace(XMPConst.TYPE_TEXT, "xmpT")
        registerNamespace(XMPConst.TYPE_PAGED_FILE, "xmpTPg")
        registerNamespace(XMPConst.TYPE_GRAPHICS, "xmpG")
        registerNamespace(XMPConst.TYPE_IMAGE, "xmpGImg")
        registerNamespace(XMPConst.TYPE_FONT, "stFnt")
        registerNamespace(XMPConst.TYPE_DIMENSIONS, "stDim")
        registerNamespace(XMPConst.TYPE_AREA, "stArea")
        registerNamespace(XMPConst.TYPE_RESOURCE_EVENT, "stEvt")
        registerNamespace(XMPConst.TYPE_RESOURCE_REF, "stRef")
        registerNamespace(XMPConst.TYPE_ST_VERSION, "stVer")
        registerNamespace(XMPConst.TYPE_ST_JOB, "stJob")
        registerNamespace(XMPConst.TYPE_MANIFEST_ITEM, "stMfs")
        registerNamespace(XMPConst.TYPE_IDENTIFIERQUAL, "xmpidq")
    }

    /**
     * Determines if a name is an alias, and what it is aliased to.
     *
     * @param aliasNS   The namespace URI of the alias. Must not be `null` or the empty string.
     * @param aliasProp The name of the alias.
     *                  May be an arbitrary path expression path, must not be `null` or the empty string.
     * @return Returns the `XMPAliasInfo` for the given alias namespace and property
     *         or `null` if there is no such alias.
     */
    public fun resolveAlias(aliasNS: String, aliasProp: String): XMPAliasInfo? {

        val aliasPrefix = getNamespacePrefix(aliasNS) ?: return null

        return snapshot.value.aliases[aliasPrefix + aliasProp]
    }

    /**
     * Searches for registered aliases.
     *
     * @param qname an XML conform qname
     * @return Returns if an alias definition for the given qname to another
     *         schema and property is registered.
     */
    public fun findAlias(qname: String): XMPAliasInfo? =
        snapshot.value.aliases[qname]

    /**
     * Collects all aliases that are contained in the provided namespace.
     * If nothing is found, an empty set is returned.
     *
     * @param aliasNS a schema namespace URI
     * @return Returns all alias infos from aliases that are contained in the provided namespace.
     */
    public fun findAliases(aliasNS: String): Set<XMPAliasInfo> {

        val current = snapshot.value

        val prefix = current.namespaceToPrefix[aliasNS] ?: return emptySet()

        val result = mutableSetOf<XMPAliasInfo>()

        for ((qname, alias) in current.aliases) {

            if (qname.startsWith(prefix))
                result.add(alias)
        }

        return result
    }

    /**
     * Associates an alias name with an actual name.
     *
     * Define a alias mapping from one namespace/property to another. Both
     * property names must be simple names. An alias can be a direct mapping,
     * where the alias and actual have the same data type. It is also possible
     * to map a simple alias to an item in an array. This can either be to the
     * first item in the array, or to the 'x-default' item in an alt-text array.
     * Multiple alias names may map to the same actual, as long as the forms
     * match. Reregistering an alias that already exists throws
     * [XMPException], even when the mapping is identical - like the Adobe
     * original, whose documentation promises a no-op the code does not
     * implement.
     * Note: This method is only called by [registerStandardAliases] during
     * initialisation and by clients registering custom aliases.
     *
     * @param aliasNS    The namespace URI for the alias. Must not be null or the empty
     * string.
     * @param aliasProp  The name of the alias. Must be a simple name, not null or the
     * empty string and not a general path expression.
     * @param actualNS   The namespace URI for the actual. Must not be null or the
     * empty string.
     * @param actualProp The name of the actual. Must be a simple name, not null or the
     * empty string and not a general path expression.
     * @param aliasForm  Provides options for aliases for simple aliases to array
     * items. This is needed to know what kind of array to create if
     * set for the first time via the simple alias. Pass
     * `XMP_NoOptions`, the default value, for all
     * direct aliases regardless of whether the actual data type is
     * an array or not (see [AliasOptions]).
     */
    @Suppress("ThrowsCount")
    public fun registerAlias(
        aliasNS: String,
        aliasProp: String,
        actualNS: String,
        actualProp: String,
        aliasForm: AliasOptions?
    ) {

        if (aliasNS.isEmpty())
            throw XMPException(XMPErrorConst.EMPTY_SCHEMA_TEXT, XMPErrorConst.BADPARAM)

        if (aliasProp.isEmpty())
            throw XMPException(XMPErrorConst.EMPTY_PROPERTY_NAME_TEXT, XMPErrorConst.BADPARAM)

        if (actualNS.isEmpty())
            throw XMPException(XMPErrorConst.EMPTY_SCHEMA_TEXT, XMPErrorConst.BADPARAM)

        if (actualProp.isEmpty())
            throw XMPException(XMPErrorConst.EMPTY_PROPERTY_NAME_TEXT, XMPErrorConst.BADPARAM)

        /* Fix the alias options */
        val aliasOpts = if (aliasForm != null)
            AliasOptions(
                XMPNodeUtils.verifySetOptions(
                    aliasForm.toPropertyOptions(),
                    null
                ).getOptions()
            )
        else
            AliasOptions()

        if (simplePropertyPattern.containsMatchIn(aliasProp) || simplePropertyPattern.containsMatchIn(actualProp))
            throw XMPException("Alias and actual property names must be simple", XMPErrorConst.BADXPATH)

        /* Retry loop: validate against a snapshot, swap atomically, retry on concurrent change. */

        while (true) {

            val current = snapshot.value

            /* Check if both namespaces are registered */
            val aliasPrefix = current.namespaceToPrefix[aliasNS]
                ?: throw XMPException("Alias namespace is not registered", XMPErrorConst.BADSCHEMA)

            val actualPrefix = current.namespaceToPrefix[actualNS]
                ?: throw XMPException("Actual namespace is not registered", XMPErrorConst.BADSCHEMA)

            val key = aliasPrefix + aliasProp

            /* Check if alias is already existing */
            if (current.aliases.containsKey(key))
                throw XMPException("Alias is already existing", XMPErrorConst.BADPARAM)

            if (current.aliases.containsKey(actualPrefix + actualProp))
                throw XMPException(
                    "Actual property is already an alias, use the base property", XMPErrorConst.BADPARAM
                )

            val aliasInfo: XMPAliasInfo = object : XMPAliasInfo {

                override fun getNamespace(): String = actualNS

                override fun getPrefix(): String = actualPrefix

                override fun getPropName(): String = actualProp

                override fun getAliasForm(): AliasOptions = aliasOpts

                override fun toString(): String =
                    actualPrefix + actualProp + " NS(" + actualNS + "), FORM (" + getAliasForm() + ")"
            }

            val next = Snapshot(
                namespaceToPrefix = current.namespaceToPrefix,
                prefixToNamespace = current.prefixToNamespace,
                aliases = current.aliases + (key to aliasInfo)
            )

            if (snapshot.compareAndSet(current, next))
                return
        }
    }

    /**
     * @return Returns the registered aliases as read-only map, where the key is the "qname"
     * (prefix and name) and the value an `XMPAliasInfo`-object.
     */
    public fun getAliases(): Map<String, XMPAliasInfo> =
        snapshot.value.aliases

    /**
     * Register the standard aliases.
     * Note: This method is only called by the constructor.
     */
    @Suppress("StringLiteralDuplication", "LongMethod")
    private fun registerStandardAliases() {

        val aliasToArrayOrdered = AliasOptions().setArrayOrdered(true)
        val aliasToArrayAltText = AliasOptions().setArrayAltText(true)

        /* Aliases from XMP to DC. */
        registerAlias(
            XMPConst.NS_XMP,
            "Author",
            XMPConst.NS_DC,
            "creator",
            aliasToArrayOrdered
        )
        registerAlias(
            XMPConst.NS_XMP,
            "Authors",
            XMPConst.NS_DC,
            "creator",
            null
        )
        registerAlias(
            XMPConst.NS_XMP,
            "Description",
            XMPConst.NS_DC,
            "description",
            null
        )
        registerAlias(
            XMPConst.NS_XMP,
            "Format",
            XMPConst.NS_DC,
            "format",
            null
        )
        registerAlias(
            XMPConst.NS_XMP,
            "Keywords",
            XMPConst.NS_DC,
            "subject",
            null
        )
        registerAlias(
            XMPConst.NS_XMP,
            "Locale",
            XMPConst.NS_DC,
            "language",
            null
        )
        registerAlias(
            XMPConst.NS_XMP,
            "Title",
            XMPConst.NS_DC,
            "title",
            null
        )
        registerAlias(
            XMPConst.NS_XMP_RIGHTS,
            "Copyright",
            XMPConst.NS_DC,
            "rights",
            null
        )

        /* Aliases from PDF to DC and XMP. */
        registerAlias(
            XMPConst.NS_PDF,
            "Author",
            XMPConst.NS_DC,
            "creator",
            aliasToArrayOrdered
        )
        registerAlias(
            XMPConst.NS_PDF,
            "BaseURL",
            XMPConst.NS_XMP,
            "BaseURL",
            null
        )
        registerAlias(
            XMPConst.NS_PDF,
            "CreationDate",
            XMPConst.NS_XMP,
            "CreateDate",
            null
        )
        registerAlias(
            XMPConst.NS_PDF,
            "Creator",
            XMPConst.NS_XMP,
            "CreatorTool",
            null
        )
        registerAlias(
            XMPConst.NS_PDF,
            "ModDate",
            XMPConst.NS_XMP,
            "ModifyDate",
            null
        )
        registerAlias(
            XMPConst.NS_PDF,
            "Subject",
            XMPConst.NS_DC,
            "description",
            aliasToArrayAltText
        )
        registerAlias(
            XMPConst.NS_PDF,
            "Title",
            XMPConst.NS_DC,
            "title",
            aliasToArrayAltText
        )

        /* Aliases from PHOTOSHOP to DC and XMP. */
        registerAlias(
            XMPConst.NS_PHOTOSHOP,
            "Author",
            XMPConst.NS_DC,
            "creator",
            aliasToArrayOrdered
        )
        registerAlias(
            XMPConst.NS_PHOTOSHOP,
            "Caption",
            XMPConst.NS_DC,
            "description",
            aliasToArrayAltText
        )
        registerAlias(
            XMPConst.NS_PHOTOSHOP,
            "Copyright",
            XMPConst.NS_DC,
            "rights",
            aliasToArrayAltText
        )
        registerAlias(
            XMPConst.NS_PHOTOSHOP,
            "Keywords",
            XMPConst.NS_DC,
            "subject",
            null
        )
        registerAlias(
            XMPConst.NS_PHOTOSHOP,
            "Marked",
            XMPConst.NS_XMP_RIGHTS,
            "Marked",
            null
        )
        registerAlias(
            XMPConst.NS_PHOTOSHOP,
            "Title",
            XMPConst.NS_DC,
            "title",
            aliasToArrayAltText
        )
        registerAlias(
            XMPConst.NS_PHOTOSHOP,
            "WebStatement",
            XMPConst.NS_XMP_RIGHTS,
            "WebStatement",
            null
        )

        /* Aliases from TIFF and EXIF to DC and XMP. */
        registerAlias(
            XMPConst.NS_TIFF,
            "Artist",
            XMPConst.NS_DC,
            "creator",
            aliasToArrayOrdered
        )
        registerAlias(
            XMPConst.NS_TIFF,
            "Copyright",
            XMPConst.NS_DC,
            "rights",
            null
        )
        registerAlias(
            XMPConst.NS_TIFF,
            "DateTime",
            XMPConst.NS_XMP,
            "ModifyDate",
            null
        )
        registerAlias(
            XMPConst.NS_TIFF,
            "ImageDescription",
            XMPConst.NS_DC,
            "description",
            null
        )
        registerAlias(
            XMPConst.NS_TIFF,
            "Software",
            XMPConst.NS_XMP,
            "CreatorTool",
            null
        )

        /* Aliases from PNG (Acrobat ImageCapture) to DC and XMP. */
        registerAlias(
            XMPConst.NS_PNG,
            "Author",
            XMPConst.NS_DC,
            "creator",
            aliasToArrayOrdered
        )
        registerAlias(
            XMPConst.NS_PNG,
            "Copyright",
            XMPConst.NS_DC,
            "rights",
            aliasToArrayAltText
        )
        registerAlias(
            XMPConst.NS_PNG,
            "CreationTime",
            XMPConst.NS_XMP,
            "CreateDate",
            null
        )
        registerAlias(
            XMPConst.NS_PNG,
            "Description",
            XMPConst.NS_DC,
            "description",
            aliasToArrayAltText
        )
        registerAlias(
            XMPConst.NS_PNG,
            "ModificationTime",
            XMPConst.NS_XMP,
            "ModifyDate",
            null
        )
        registerAlias(
            XMPConst.NS_PNG,
            "Software",
            XMPConst.NS_XMP,
            "CreatorTool",
            null
        )
        registerAlias(
            XMPConst.NS_PNG,
            "Title",
            XMPConst.NS_DC,
            "title",
            aliasToArrayAltText
        )
    }
}
