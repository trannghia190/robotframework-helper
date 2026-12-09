package com.github.nghiatm.robotframeworkplugin;

import com.github.nghiatm.robotframeworkplugin.psi.RobotKeywordProvider;
import com.github.nghiatm.robotframeworkplugin.psi.RobotLexer;
import com.github.nghiatm.robotframeworkplugin.psi.RobotParser;
import com.github.nghiatm.robotframeworkplugin.psi.RobotTokenTypes;
import com.intellij.lang.ASTNode;
import com.intellij.lang.PsiBuilder;
import com.intellij.psi.tree.IElementType;
import org.junit.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Runs the production {@link RobotParser} over the production {@link RobotLexer} using a lightweight
 * in-memory {@link PsiBuilder} (a dynamic proxy). No IntelliJ application bootstrap is required, so
 * this exercises the real parser/AST building logic for the ticket cases automatically.
 */
public class RobotParserAstSmokeTest {

    private static final String KEYWORD = "*** Keywords ***\nK\n";

    private static final class Tok {
        final IElementType type;
        final int start;
        final int end;

        Tok(IElementType type, int start, int end) {
            this.type = type;
            this.start = start;
            this.end = end;
        }
    }

    private static final class Node {
        IElementType type;
        String text;
        boolean leaf;
        int start;
        int end;
        final List<Node> children = new ArrayList<>();
    }

    private final List<String> flattened = new ArrayList<>();

    private List<String> parseFlat(String text) {
        flattened.clear();
        List<Tok> toks = lex(text);
        new RobotParser().parse(RobotTokenTypes.FILE, newBuilder(text, toks));
        return flattened;
    }

    private static ASTNode dummyAstNode() {
        return (ASTNode) Proxy.newProxyInstance(
                RobotParserAstSmokeTest.class.getClassLoader(),
                new Class<?>[]{ASTNode.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "equals":
                            return proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "toString":
                            return "ASTNode";
                        default:
                            break;
                    }
                    Class<?> returnType = method.getReturnType();
                    if (returnType == int.class) {
                        return 0;
                    }
                    if (returnType == long.class) {
                        return 0L;
                    }
                    if (returnType == boolean.class) {
                        return false;
                    }
                    if (returnType == short.class) {
                        return (short) 0;
                    }
                    if (returnType == byte.class) {
                        return (byte) 0;
                    }
                    if (returnType == char.class) {
                        return (char) 0;
                    }
                    if (returnType == float.class) {
                        return 0f;
                    }
                    if (returnType == double.class) {
                        return 0d;
                    }
                    return null;
                });
    }

    private List<Tok> lex(String text) {
        RobotLexer lexer = new RobotLexer(RobotKeywordProvider.getInstance());
        lexer.start(text, 0, text.length(), 0);
        List<Tok> toks = new ArrayList<>();
        while (lexer.getTokenType() != null) {
            toks.add(new Tok(lexer.getTokenType(), lexer.getTokenStart(), lexer.getTokenEnd()));
            if (lexer.getTokenEnd() >= text.length()) {
                break;
            }
            lexer.advance();
        }
        return toks;
    }

    private PsiBuilder newBuilder(String text, List<Tok> toks) {
        return (PsiBuilder) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{PsiBuilder.class}, new BuilderHandler(text, toks));
    }

    private final class BuilderHandler implements InvocationHandler {
        private final String text;
        private final List<Tok> toks;
        private final Node root = new Node();
        private final Deque<Node> open = new ArrayDeque<>();
        private final Map<Object, Node> markerNodes = new IdentityHashMap<>();
        private int cur;

        BuilderHandler(String text, List<Tok> toks) {
            this.text = text;
            this.toks = toks;
            this.cur = skip(0);
        }

        private int skip(int index) {
            int i = index;
            while (i < toks.size() && (toks.get(i).type == RobotTokenTypes.WHITESPACE
                    || toks.get(i).type == RobotTokenTypes.COMMENT)) {
                i++;
            }
            return i;
        }

        private Node parent() {
            return open.isEmpty() ? root : open.peek();
        }

        private Object newMarker(Node node) {
            Object marker = Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{PsiBuilder.Marker.class}, new MarkerHandler(node));
            markerNodes.put(marker, node);
            return marker;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            switch (method.getName()) {
                case "mark": {
                    Node node = new Node();
                    node.start = cur;
                    parent().children.add(node);
                    open.push(node);
                    return newMarker(node);
                }
                case "eof":
                    return cur >= toks.size();
                case "getTokenType":
                    return cur >= toks.size() ? null : toks.get(cur).type;
                case "getTokenText":
                    return cur >= toks.size() ? null : text.substring(toks.get(cur).start, toks.get(cur).end);
                case "rawLookup": {
                    int index = cur + (Integer) args[0];
                    return index < 0 || index >= toks.size() ? null : toks.get(index).type;
                }
                case "getCurrentOffset":
                    return cur >= toks.size() ? text.length() : toks.get(cur).start;
                case "getOriginalText":
                    return text;
                case "advanceLexer": {
                    if (cur < toks.size()) {
                        Tok tok = toks.get(cur);
                        Node leaf = new Node();
                        leaf.leaf = true;
                        leaf.type = tok.type;
                        leaf.text = text.substring(tok.start, tok.end);
                        parent().children.add(leaf);
                        cur = skip(cur + 1);
                    }
                    return null;
                }
                case "getTreeBuilt": {
                    flatten(root);
                    return dummyAstNode();
                }
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "PsiBuilder";
                default:
                    throw new UnsupportedOperationException("PsiBuilder." + method.getName());
            }
        }

        private final class MarkerHandler implements InvocationHandler {
            private final Node node;

            MarkerHandler(Node node) {
                this.node = node;
            }

            @Override
            public Object invoke(Object proxy, Method method, Object[] args) {
                switch (method.getName()) {
                    case "done":
                        node.type = (IElementType) args[0];
                        node.end = cur;
                        close(node);
                        return null;
                    case "doneBefore": {
                        node.type = (IElementType) args[0];
                        Node before = markerNodes.get(args[1]);
                        node.end = before == null ? cur : before.start;
                        close(node);
                        return null;
                    }
                    case "equals":
                        return proxy == args[0];
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "toString":
                        return "Marker";
                    default:
                        throw new UnsupportedOperationException("Marker." + method.getName());
                }
            }

            private void close(Node target) {
                while (!open.isEmpty()) {
                    if (open.pop() == target) {
                        return;
                    }
                }
            }
        }
    }

    private void flatten(Node node) {
        if (node.leaf) {
            flattened.add(node.type + "|" + node.text);
            return;
        }
        if (node.type != null) {
            flattened.add(node.type + "|*");
        }
        for (Node child : node.children) {
            flatten(child);
        }
    }

    @Test
    public void varStatementBuildsVariableDefinition() {
        List<String> flat = parseFlat(KEYWORD + "    VAR    ${TEST}    test value    scope=TEST\n");
        assertTrue(flat.toString(), flat.contains("RESERVED_WORD|VAR"));
        assertTrue("VAR target is a variable definition: " + flat, flat.contains("VARIABLE_DEFINITION|*"));
        assertTrue("target id: " + flat, flat.contains("VARIABLE_DEFINITION_ID|*"));
        assertTrue("target token: " + flat, flat.contains("VARIABLE_DEFINITION|${TEST}"));
        assertTrue("value arg: " + flat, flat.contains("ARGUMENT|test value"));
        assertTrue("scope arg: " + flat, flat.contains("ARGUMENT|scope=TEST"));
        assertFalse("value must not be a keyword: " + flat, flat.contains("KEYWORD|test value"));
    }

    @Test
    public void whileOptionsAreArguments() {
        List<String> flat = parseFlat(KEYWORD + "    WHILE    True    limit=100    on_limit=pass\n    END\n");
        assertTrue(flat.toString(), flat.contains("RESERVED_WORD|WHILE"));
        assertTrue("condition: " + flat, flat.contains("ARGUMENT|True"));
        assertTrue("limit: " + flat, flat.contains("ARGUMENT|limit=100"));
        assertTrue("on_limit: " + flat, flat.contains("ARGUMENT|on_limit=pass"));
        assertFalse("limit must not be a keyword: " + flat, flat.contains("KEYWORD|limit=100"));
    }

    @Test
    public void returnArgumentsAreArguments() {
        List<String> flat = parseFlat(KEYWORD + "    RETURN    a    b\n");
        assertTrue(flat.toString(), flat.contains("RESERVED_WORD|RETURN"));
        assertTrue("a: " + flat, flat.contains("ARGUMENT|a"));
        assertTrue("b: " + flat, flat.contains("ARGUMENT|b"));
        assertFalse("a must not be a keyword: " + flat, flat.contains("KEYWORD|a"));
    }

    @Test
    public void inlinePythonIsSingleVariable() {
        List<String> flat = parseFlat(KEYWORD + "    Log    ${{ 1 + 2 }}\n");
        assertTrue("single variable token: " + flat, flat.contains("VARIABLE|${{ 1 + 2 }}"));
    }

    /**
     * A variable definition on a new line after the WHILE loop options
     * ({@code limit=}/{@code on_limit=}) must start its own top-level
     * VARIABLE_DEFINITION statement, not be swallowed into the options'
     * KEYWORD_STATEMENT. Otherwise a later reference to the variable cannot
     * resolve to it.
     */
    @Test
    public void variableDefinitionAfterWhileOptionsIsTopLevel() {
        List<String> flat = parseFlat(
                "*** Test Cases ***\nT\n"
                        + "    WHILE    True    limit=100    on_limit=pass\n"
                        + "        ${a}=    Get Something\n"
                        + "        IF    ${a} == 1\n"
                        + "            RETURN\n"
                        + "        END\n"
                        + "    END\n");
        assertTrue("WHILE options: " + flat, flat.contains("ARGUMENT|limit=100"));
        assertTrue("WHILE options: " + flat, flat.contains("ARGUMENT|on_limit=pass"));
        int start = flat.indexOf("VARIABLE_DEFINITION|*");
        assertTrue("a top-level VARIABLE_DEFINITION must wrap ${a}: " + flat, start >= 0);
        assertTrue("${a} id: " + flat, flat.contains("VARIABLE_DEFINITION_ID|*"));
        assertTrue("${a} token: " + flat, flat.contains("VARIABLE_DEFINITION|${a}"));
        // The definition element must directly wrap its id (not be nested inside
        // the WHILE-options KEYWORD_STATEMENT).
        int idIndex = flat.indexOf("VARIABLE_DEFINITION_ID|*");
        assertEquals("VARIABLE_DEFINITION|* must immediately precede its id: " + flat,
                "VARIABLE_DEFINITION|*", flat.get(idIndex - 1));
    }
}
