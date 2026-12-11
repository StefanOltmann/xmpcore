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

import de.stefan_oltmann.xmp.internal.QName
import de.stefan_oltmann.xmp.internal.XMPErrorConst
import de.stefan_oltmann.xmp.internal.XMPNode
import de.stefan_oltmann.xmp.internal.XMPNodeUtils.findNode
import de.stefan_oltmann.xmp.internal.XMPNodeUtils.findSchemaNode
import de.stefan_oltmann.xmp.internal.XMPPath
import de.stefan_oltmann.xmp.internal.XMPPathParser.expandXPath
import de.stefan_oltmann.xmp.options.IteratorOptions
import de.stefan_oltmann.xmp.options.PropertyOptions

/**
 * Interface for the `XMPMeta` iteration services.
 * `XMPIterator` provides a uniform means to iterate over the
 * schema and properties within an XMP object.
 *
 * The iteration over the schema and properties within an XMP object is very
 * complex. It is helpful to have a thorough understanding of the XMP data tree.
 * One way to learn this is to create some complex XMP and examine the output of
 * `XMPMeta#toString`. This is also described in the XMP
 * Specification, in the XMP Data Model chapter.
 *
 * The top of the XMP data tree is a single root node. This does not explicitly
 * appear in the dump and is never visited by an iterator (that is, it is never
 * returned from `XMPIterator#next()`). Beneath the root are
 * schema nodes. These are just collectors for top level properties in the same
 * namespace. They are created and destroyed implicitly. Beneath the schema
 * nodes are the property nodes. The nodes below a property node depend on its
 * type (simple, struct, or array) and whether it has qualifiers.
 *
 * An `XMPIterator` is created by XMPMeta#interator() constructor
 * defines a starting point for the iteration and options that control how it
 * proceeds. By default the iteration starts at the root and visits all nodes
 * beneath it in a depth first manner. The root node is not visited, the first
 * visited node is a schema node. You can provide a schema name or property path
 * to select a different starting node. By default this visits the named root
 * node first then all nodes beneath it in a depth first manner.
 *
 * The `XMPIterator#next()` method delivers the schema URI, path,
 * and option flags for the node being visited. If the node is simple it also
 * delivers the value. Qualifiers for this node are visited next. The fields of
 * a struct or items of an array are visited after the qualifiers of the parent.
 *
 * The options to control the iteration are:
 *
 *  * JUST_CHILDREN - Visit just the immediate children of the root. Skip
 * the root itself and all nodes below the immediate children. This omits the
 * qualifiers of the immediate children, the qualifier nodes being below what
 * they qualify, default is to visit the complete subtree.
 *  * JUST_LEAFNODES - Visit just the leaf property nodes and their
 * qualifiers.
 *  * JUST_LEAFNAME - Return just the leaf component of the node names.
 * The default is to return the full xmp path.
 *  * OMIT_QUALIFIERS - Do not visit the qualifiers.
 *
 * `next()` returns `XMPPropertyInfo`-objects and throws
 * a `NoSuchElementException` if there are no more properties to
 * return.
 */
public class XMPIterator(
    xmp: XMPMeta,
    schemaNS: String?,
    propPath: String?,
    options: IteratorOptions?
) : Iterator<XMPPropertyInfo> {

    private val options: IteratorOptions

    /**
     * the base namespace of the property path, will be changed during the iteration.
     */
    private var baseNS: String? = null

    /**
     * The iterator that prepared the property waiting for delivery. [NodeIterator.reportNode]
     * updates it, so it is always the owner of the node the pending property describes.
     */
    private var preparedOwner: NodeIterator? = null

    /**
     * The owner of the property the last `next()` call delivered, or null before the
     * first delivery. [skipSubtree] and [skipSiblings] act on this iterator, which stays
     * correct even when a look-ahead [hasNext] call already prepared a deeper property.
     */
    private var lastDeliveredOwner: NodeIterator? = null

    /**
     * the node iterator doing the work.
     */
    private var nodeIterator: Iterator<XMPPropertyInfo>? = null

    /**
     * Constructor with optionsl initial values. If `propName` is provided,
     * `schemaNS` has also be provided.
     *
     * @param xmp      the iterated metadata object.
     * @param schemaNS the iteration is reduced to this schema (optional)
     * @param propPath the iteration is redurce to this property within the `schemaNS`
     * @param options  advanced iteration options, see [IteratorOptions]
     *
     */
    init {

        /* Make sure that options is defined at least with defaults */
        this.options = options ?: IteratorOptions()

        /* The start node of the iteration depending on the schema and property filter */
        var startNode: XMPNode?
        var initialPath: String? = null
        val baseSchema = !schemaNS.isNullOrEmpty()
        val baseProperty = !propPath.isNullOrEmpty()

        when {

            !baseSchema && !baseProperty -> {

                /* Complete tree will be iterated */
                startNode = xmp.root
            }

            baseSchema && baseProperty -> {

                /* Schema and property node provided */

                val path = expandXPath(schemaNS, propPath)

                /* Base path is the prop path without the property leaf */
                val basePath = XMPPath()

                for (i in 0 until path.size() - 1)
                    basePath.add(path.getSegment(i))

                startNode = findNode(xmp.root, path, false, null)
                baseNS = schemaNS
                initialPath = basePath.toString()
            }

            baseSchema && !baseProperty -> {

                /* Only Schema provided */
                startNode = findSchemaNode(xmp.root, schemaNS, false)
            }

            else -> {

                /*
                 * !baseSchema  &&  baseProperty
                 * No schema but property provided -> error
                 */
                throw XMPException("Schema namespace URI is required", XMPErrorConst.BADSCHEMA)
            }
        }

        /* Create iterator */
        if (startNode != null) {

            if (!this.options.isJustChildren())
                nodeIterator = NodeIterator(startNode, initialPath, 1)
            else
                nodeIterator = NodeIteratorChildren(startNode, initialPath)

        } else {

            nodeIterator = emptySequence<XMPPropertyInfo>().iterator()
        }
    }

    /**
     * Skip the subtree below the node the last `next()` call delivered. A look-ahead
     * `hasNext()` call may already have prepared a property from inside that subtree;
     * the preparation is dropped, so the iteration continues with the next sibling.
     * Does nothing before the first delivery.
     */
    public fun skipSubtree() {
        lastDeliveredOwner?.skipOwnSubtree()
    }

    /**
     * Skip the subtree below and remaining siblings of the node the last `next()`
     * call delivered, then continue with the parent's next sibling.
     */
    public fun skipSiblings() {
        val owner = lastDeliveredOwner ?: return

        owner.skipOwnSubtree()
        owner.skipOwnRemainingSiblings()
    }

    override fun hasNext(): Boolean =
        nodeIterator?.hasNext() ?: false

    override fun next(): XMPPropertyInfo {

        val iterator = nodeIterator

        if (iterator == null || !iterator.hasNext())
            throw NoSuchElementException("There are no more nodes to return")

        /* The pending property belongs to this iterator's node; remember it for skipSubtree. */
        lastDeliveredOwner = preparedOwner

        return iterator.next()
    }

    /**
     * The `XMPIterator` implementation.
     * It first returns the node itself, then recursivly the children and qualifier of the node.
     */
    private open inner class NodeIterator : Iterator<XMPPropertyInfo> {

        /**
         * the state of the iteration.
         */
        private var state = ITERATE_NODE

        /**
         * the currently visited node.
         */
        private var visitedNode: XMPNode? = null

        /**
         * the recursively accumulated path.
         */
        private var path: String? = null

        /**
         * The iterator of the node that contains this iterator's node, or null for the
         * iterator that starts the whole iteration.
         */
        private var parentIterator: NodeIterator? = null

        /**
         * the iterator that goes through the children and qualifier list.
         */
        protected var childrenIterator: Iterator<XMPNode>? = null

        /**
         * index of node with parent, only interesting for arrays.
         */
        private var index = 0

        /**
         * the iterator for each child.
         */
        private var subIterator = emptySequence<XMPPropertyInfo>().iterator()

        /**
         * the cached `PropertyInfo` to return.
         */
        protected var returnProperty: XMPPropertyInfo? = null

        /**
         * Default constructor.
         */
        constructor()

        /**
         * Constructor for the node iterator.
         *
         * @param visitedNode    the currently visited node
         * @param parentPath     the accumulated path of the node
         * @param index          the index within the parent node (only for arrays)
         * @param parentIterator the iterator of the containing node, or null for the start
         */
        constructor(
            visitedNode: XMPNode,
            parentPath: String?,
            index: Int,
            parentIterator: NodeIterator? = null
        ) {

            this.visitedNode = visitedNode

            this.parentIterator = parentIterator

            state = ITERATE_NODE

            if (visitedNode.options.isSchemaNode())
                baseNS = visitedNode.name

            /* For all but the root node and schema nodes */
            path = accumulatePath(visitedNode, parentPath, index)
        }

        /**
         * Prepares the next node to return if not already done.
         *
         * @see Iterator.hasNext
         */
        override fun hasNext(): Boolean {

            if (returnProperty != null)
                return true /* HasNext has been called before */

            /* Find next node */
            return when (state) {

                ITERATE_NODE -> reportNode()

                ITERATE_CHILDREN -> hasChildrenLeft()

                ITERATE_DONE -> false

                else -> hasQualifiersLeft()
            }
        }

        /**
         * Prepares the next property while iterating the children of the visited node.
         */
        private fun hasChildrenLeft(): Boolean {

            val node = requireNotNull(visitedNode)

            val iterator = childrenIterator ?: node.iterateChildren().also { childrenIterator = it }

            val hasNext = iterateChildren(iterator)

            if (!hasNext && node.hasQualifier() && !options.isOmitQualifiers()) {

                state = ITERATE_QUALIFIER

                childrenIterator = null

                return this.hasNext()
            }

            /* Keep the exhausted state, so a later poll cannot re-enter the whole subtree. */
            if (!hasNext)
                state = ITERATE_DONE

            return hasNext
        }

        /**
         * Prepares the next property while iterating the qualifiers of the visited node.
         */
        private fun hasQualifiersLeft(): Boolean {

            val node = requireNotNull(visitedNode)

            val iterator = childrenIterator ?: node.iterateQualifier().also { childrenIterator = it }

            val hasNext = iterateChildren(iterator)

            if (!hasNext)
                state = ITERATE_DONE

            return hasNext
        }

        /**
         * Sets the returnProperty as next item or recurses into `hasNext()`.
         *
         * @return Returns if there is a next item to return.
         */
        protected fun reportNode(): Boolean {

            state = ITERATE_CHILDREN

            val node = visitedNode

            if (node == null || node.parent == null)
                return hasNext()

            /* Skip non-leaf nodes in case JUST_LEAFNODES is set */
            if (options.isJustLeafnodes() && node.hasChildren())
                return hasNext()

            returnProperty = createPropertyInfo(node, baseNS, path)

            /* The pending property belongs to this iterator; skipSubtree targets it. */
            preparedOwner = this

            return true
        }

        /**
         * Handles the iteration of the children or qualfier.
         *
         * @return Returns if there are more elements available.
         */
        private fun iterateChildren(iterator: Iterator<XMPNode>): Boolean {

            /*
             * Create sub iterator for every child, if its the first child
             * visited or the former child is finished
             */
            var hasNext = subIterator.hasNext()

            if (!hasNext && iterator.hasNext()) {

                val child = iterator.next()

                index++

                subIterator = NodeIterator(child, path, index, this)

                hasNext = subIterator.hasNext()
            }

            if (hasNext) {

                returnProperty = subIterator.next()

                /* We have more available */
                return true
            }

            /* There are no more children - end iteration. */
            return false
        }

        /**
         * Calls hasNext() and returnes the prepared node. Afterward its set to null.
         * The existance of returnProperty indicates if there is a next node, otherwise
         * an exceptio is thrown.
         *
         * @see Iterator.next
         */
        override fun next(): XMPPropertyInfo {

            if (!hasNext())
                throw NoSuchElementException("There are no more nodes to return")

            val result = requireNotNull(returnProperty)

            returnProperty = null

            return result
        }

        /**
         * Ends the subtree below the node this iterator last delivered: if a look-ahead
         * `hasNext()` call already prepared a property inside that subtree, the prepared
         * property chain is dropped so the parent advances to the next sibling.
         */
        open fun skipOwnSubtree() {

            if (isStrictAncestorOf(preparedOwner))
                (this@XMPIterator.nodeIterator as? NodeIterator)?.dropPreparedProperties()

            state = ITERATE_DONE
            childrenIterator = null
            returnProperty = null
        }

        /**
         * Drops the prepared property of this iterator and recursively of its active
         * sub-iterator, so nothing from inside a skipped subtree is delivered.
         */
        private fun dropPreparedProperties() {

            returnProperty = null

            (subIterator as? NodeIterator)?.dropPreparedProperties()

            preparedOwner = null
        }

        /**
         * Ends the iteration of this node's remaining siblings at its parent's level, so
         * the parent advances to its next sibling; the parent's qualifiers stay visited.
         * The iterator that starts the whole iteration has no parent, so its siblings are
         * outside the iteration and nothing changes there.
         */
        open fun skipOwnRemainingSiblings() {

            val parent = parentIterator ?: return

            val expectedParentState = if (visitedNode?.options?.isQualifier() == true)
                ITERATE_QUALIFIER
            else
                ITERATE_CHILDREN

            if (parent.state != expectedParentState)
                return

            if (parent.isStrictAncestorOf(preparedOwner))
                (this@XMPIterator.nodeIterator as? NodeIterator)?.dropPreparedProperties()

            parent.skipRemainingChildren()
        }

        /**
         * Ends this iterator's current child or qualifier iteration, including any active
         * sub-iterator that a look-ahead call may already have opened on the next sibling.
         */
        private fun skipRemainingChildren() {
            childrenIterator = emptySequence<XMPNode>().iterator()
            subIterator = emptySequence<XMPPropertyInfo>().iterator()
        }

        /**
         * Returns true when [candidate] is a descendant iterator strictly below this one.
         */
        private fun isStrictAncestorOf(candidate: NodeIterator?): Boolean {

            var current = candidate?.parentIterator

            while (current != null) {

                if (current === this)
                    return true

                current = current.parentIterator
            }

            return false
        }

        /**
         * @param currNode     the node that will be added to the path.
         * @param parentPath   the path up to this node.
         * @param currentIndex the current array index if an arrey is traversed
         * @return Returns the updated path.
         */
        protected fun accumulatePath(currNode: XMPNode, parentPath: String?, currentIndex: Int): String? {

            val parent = currNode.parent

            if (parent == null || currNode.options.isSchemaNode())
                return null

            val separator: String
            val segmentName: String?

            if (parent.options.isArray()) {
                separator = ""
                segmentName = "[$currentIndex]"
            } else {
                separator = "/"
                segmentName = currNode.name
            }

            return if (parentPath.isNullOrEmpty()) {

                segmentName

            } else if (options.isJustLeafname()) {

                val name = requireNotNull(segmentName)

                if (!name.startsWith("?"))
                    name
                else
                    name.substring(1) /* Qualifier */

            } else {

                parentPath + separator + segmentName
            }
        }

        /**
         * Creates a property info object from an `XMPNode`.
         *
         * @param node   an `XMPNode`
         * @param baseNS the base namespace to report
         * @param path   the full property path
         * @return Returns a `XMPProperty`-object that serves representation of the node.
         */
        protected fun createPropertyInfo(
            node: XMPNode,
            baseNS: String?,
            path: String?
        ): XMPPropertyInfo {

            val value = if (node.options.isSchemaNode())
                null
            else
                node.value

            return object : XMPPropertyInfo {

                override fun getNamespace(): String {

                    if (node.options.isSchemaNode())
                        return baseNS ?: ""

                    /* Determine namespace of leaf node */
                    val name = node.name

                    if (name != null) {

                        val prefix = QName.parse(name).prefix

                        if (prefix != null) {

                            val namespace = XMPSchemaRegistry.getNamespaceURI(prefix)

                            if (namespace != null)
                                return namespace
                        }
                    }

                    return baseNS ?: ""
                }

                override fun getPath(): String? =
                    path

                override fun getValue(): String? =
                    value

                override fun getOptions(): PropertyOptions =
                    PropertyOptions(node.options.getOptions())

                /* The language is not reported */
                override fun getLanguage(): String? =
                    null
            }
        }
    }

    /**
     * This iterator is derived from the default `NodeIterator`,
     * and is only used for the option [IteratorOptions.JUST_CHILDREN].
     */
    private inner class NodeIteratorChildren(parentNode: XMPNode, parentPath: String?) : NodeIterator() {

        private val parentPath: String?

        private val nodeChildrenIterator: Iterator<XMPNode>

        private var index = 0

        /**
         * Set when the remaining children of the flat iteration are skipped.
         */
        private var childrenSkipped = false

        /**
         * Constructor.
         *
         * @param parentNode the node which children shall be iterated.
         * @param parentPath the full path of the former node without the leaf node.
         */
        init {

            if (parentNode.options.isSchemaNode())
                baseNS = parentNode.name

            this.parentPath = accumulatePath(parentNode, parentPath, 1)

            nodeChildrenIterator = parentNode.iterateChildren()
        }

        /**
         * Prepares the next node to return if not already done.
         *
         * @see Iterator.hasNext
         */
        override fun hasNext(): Boolean {

            /* HasNext has been called before */
            if (returnProperty != null)
                return true

            if (childrenSkipped)
                return false

            if (!nodeChildrenIterator.hasNext())
                return false

            val child = nodeChildrenIterator.next()

            index++

            var path: String? = null

            if (child.options.isSchemaNode())
                baseNS = child.name
            else if (child.parent != null)
                path = accumulatePath(child, parentPath, index)

            /* Report next property, skip not-leaf nodes in case options is set */
            if (!options.isJustLeafnodes() || !child.hasChildren()) {

                returnProperty = createPropertyInfo(child, baseNS, path)

                /* The pending property belongs to this flat iterator; skipSiblings targets it. */
                preparedOwner = this

                return true
            }

            return hasNext()
        }

        /**
         * Flat just-children iteration never descends into any child's subtree.
         */
        override fun skipOwnSubtree() = Unit

        /**
         * Ends the remaining children of the flat just-children iteration.
         */
        override fun skipOwnRemainingSiblings() {
            childrenSkipped = true
            returnProperty = null
            preparedOwner = null
        }
    }

    private companion object {

        /**
         * iteration state.
         */
        const val ITERATE_NODE = 0

        /**
         * iteration state.
         */
        const val ITERATE_CHILDREN = 1

        /**
         * iteration state.
         */
        const val ITERATE_QUALIFIER = 2

        /**
         * iteration state; reached when the subtree below the visited node was skipped.
         */
        const val ITERATE_DONE = 3
    }
}
