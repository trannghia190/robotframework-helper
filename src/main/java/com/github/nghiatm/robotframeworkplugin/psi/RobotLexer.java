package com.github.nghiatm.robotframeworkplugin.psi;

import com.intellij.lexer.LexerBase;
import com.intellij.openapi.util.text.Strings;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Stack;
import java.util.regex.Pattern;

public class RobotLexer extends LexerBase {

    protected static final int NONE = 0;
    protected static final int SETTINGS_HEADING = 1;
    protected static final int TEST_CASES_HEADING = 2;
    protected static final int KEYWORDS_HEADING = 3;
    protected static final int VARIABLES_HEADING = 4;
    protected static final int IMPORT = 5;
    protected static final int KEYWORD = 6;
    protected static final int SETTINGS = 7;
    protected static final int KEYWORD_DEFINITION = 8;
    protected static final int VARIABLE_DEFINITION = 9;
    protected static final int SYNTAX = 10;
    protected static final int GHERKIN = 11;
    protected static final int TEMPLATE_SYNTAX = 12;
    /**
     * Right after a condition-taking reserved word ({@code IF}, {@code ELSE IF} or
     * {@code WHILE}). The condition that follows is free-form text rather than a
     * keyword call, so it must not be tokenized as a keyword.
     */
    protected static final int CONDITION = 13;
    /** Inside the condition of {@code IF} / {@code ELSE IF} / {@code WHILE}. */
    protected static final int CONDITION_CONTENT = 14;
    /** Arguments following a reserved word (RETURN/EXCEPT arguments, WHILE options, VAR values). */
    protected static final int RESERVED_WORD_CONTENT = 15;
    // we might run into max int issues at some point
    private static final int RATE = 16; // this should always be the last state + 1
    private final RobotKeywordProvider keywordProvider;
    private CharSequence buffer = Strings.EMPTY_CHAR_SEQUENCE ;
    private int startOffset;
    private int endOffset;
    private int position;
    private IElementType currentToken;
    private Stack<Integer> level = new Stack<Integer>();

    private boolean isTestTemplate;

    public RobotLexer(RobotKeywordProvider provider) {
        this.keywordProvider = provider;
    }

    private static boolean isSettings(String line) {
        return line.toLowerCase().matches("\\*\\*\\* (settings?) \\*\\*\\*.*");
    }

    public static boolean isTestCases(String line) {
        return line.toLowerCase().matches("\\*\\*\\* (test cases?|tasks?) \\*\\*\\*.*");
    }

    private static boolean isKeywords(String line) {
        return line.toLowerCase().matches("\\*\\*\\* (keywords?) \\*\\*\\*.*");
    }

    private static boolean isUserKeywords(String line) {
        return line.toLowerCase().matches("\\*\\*\\* (user keywords?) \\*\\*\\*.*");
    }

    private static boolean isVariables(String line) {
        return line.toLowerCase().matches("\\*\\*\\* (variables?) \\*\\*\\*.*");
    }

    protected static int toState(List<Integer> stack) {
        int value = 0;
        if (!stack.isEmpty()) {
            int rate = 1;
            for (Integer i : stack) {
                value += i * rate;
                rate *= RATE;
            }
        }
        return value;
    }

    protected static Stack<Integer> fromState(int state) {
        Stack<Integer> stack = new Stack<Integer>();
        if (state > 0) {
            while (state > 0) {
                stack.push(state % RATE);
                state /= RATE;
            }
        }
        return stack;
    }

    @Override
    public void start(@NotNull CharSequence buffer, int startOffset, int endOffset, int initialState) {
        this.buffer = buffer;
        this.startOffset = startOffset;
        this.endOffset = endOffset;
        this.position = startOffset;
        this.level = fromState(initialState);
        this.isTestTemplate = false;
        advance();
    }

    private boolean isSpecial(int position) {
        // special is defined as whitespace or anything we do before checking the state
        return isWhitespace(position) || isNewLine(position) || isComment(position);
    }

    @Override
    public void advance() {
        if (this.position >= this.endOffset) {
            this.currentToken = null;
            return;
        }
        this.startOffset = this.position;
        int state = peekState();
        int parentState = this.level.size() > 1 ? this.level.get(this.level.size() - 2) : NONE;

        // these are based on the characters of a row at any given time
        if (isComment(this.position)) {
            if (isNewLine(this.position)) {
                this.currentToken = RobotTokenTypes.WHITESPACE;
                this.position++;
            } else if (isSuperSpace(this.position)) {
                skipWhitespace();
                this.currentToken = RobotTokenTypes.WHITESPACE;
            } else {
                this.currentToken = RobotTokenTypes.COMMENT;
                goToEndOfLine();
            }
            return;
        } else if (isNewLine(this.position)) {
            if (KEYWORD == state || IMPORT == state || SYNTAX == state || TEMPLATE_SYNTAX == state ||
                    VARIABLE_DEFINITION == state || SETTINGS == state || RESERVED_WORD_CONTENT == state) {
                if (parentState != TEMPLATE_SYNTAX && !isEllipsis(this.position)) {
                    this.level.pop();
                    advance();
                    return;
                }
                // else do nothing; keep newline on this level
            } else if (CONDITION == state) {
                // The condition ends with the line, unless it is continued with
                // an ellipsis, in which case it continues on the next line.
                if (!isEllipsis(this.position)) {
                    this.level.pop();
                    advance();
                    return;
                }
                // else do nothing; keep newline on this level
            } else if (CONDITION_CONTENT == state) {
                // The condition cell ends with the line. Both the condition state
                // and the content state have to be left, otherwise the following
                // line would still be treated as a part of the condition.
                this.level.pop();
                this.level.pop();
                advance();
                return;
            } else if (KEYWORD_DEFINITION == state && !isSpecial(this.position + 1)) {
                this.level.pop();
                advance();
                return;
            }
            this.currentToken = RobotTokenTypes.WHITESPACE;
            this.position++;
            return;
        } else if (isHeading(this.position)) {
            goToEndOfLine();
            String line = getCurrentSequence();
            this.currentToken = RobotTokenTypes.HEADING;
            if (isSettings(line)) {
                this.level.clear();
                this.level.push(SETTINGS_HEADING);
            } else if (isTestCases(line)) {
                this.level.clear();
                this.level.push(TEST_CASES_HEADING);
            } else if (isKeywords(line) || isUserKeywords(line)) {
                this.level.clear();
                this.level.push(KEYWORDS_HEADING);
            } else if (isVariables(line)) {
                this.level.clear();
                this.level.push(VARIABLES_HEADING);
            } else {
                this.currentToken = RobotTokenTypes.ERROR;
            }
            return;
        }

        // the rest is based on state
        if (NONE == state) {
            // this is the instance where no '*** setting ***' has been detected yet.
            goToEndOfLine();
            this.currentToken = RobotTokenTypes.COMMENT;
        } else {
            if (SETTINGS_HEADING == state) {
                if (isSuperSpace(this.position)) {
                    skipWhitespace();
                }
                goToNextNewLineOrSuperSpace();
                String word = getCurrentSequence();
                if (isImport(word)) {
                    this.level.push(IMPORT);
                    this.currentToken = RobotTokenTypes.IMPORT;
                } else if (this.keywordProvider.isGlobalSetting(word)) {
                    this.currentToken = RobotTokenTypes.SETTING;
                    if (this.keywordProvider.isSyntaxFollowedByKeyword(word)) {
                        if(word.contains("[Template]")){
                            this.level.push(TEMPLATE_SYNTAX);
                        }else{
                            this.level.push(SYNTAX);
                            if(word.equals("Test Template")){
                                isTestTemplate = true;
                            }
                        }
                    } else if (this.keywordProvider.isSyntaxFollowedByVariableDefinition(word)) {
                        this.level.push(SETTINGS);
                    } else if (this.keywordProvider.isSyntaxFollowedByString(word)) {
                        this.level.push(IMPORT);
                    } else {
                        goToEndOfLine();
                        this.currentToken = RobotTokenTypes.ERROR;
                    }
                } else {
                    goToEndOfLine();
                    this.currentToken = RobotTokenTypes.ERROR;
                }
            } else if (VARIABLES_HEADING == state) {
                if (isSuperSpace(this.position)) {
                    skipWhitespace();
                }
                if (isVariable(this.position)) {
                    goToVariableEnd();
                    //goToNextNewLineOrSuperSpace();
                    this.level.push(VARIABLE_DEFINITION);
                    this.currentToken = RobotTokenTypes.VARIABLE_DEFINITION;
                } else {
                    goToEndOfLine();
                    this.currentToken = RobotTokenTypes.ERROR;
                }
            } else if (TEST_CASES_HEADING == state || KEYWORDS_HEADING == state) {
                if (isSuperSpace(this.position)) {
                    skipWhitespace();
                }
                if (isVariable(this.position)) {
                    goToVariableEnd();
                    this.currentToken = RobotTokenTypes.VARIABLE_DEFINITION;
                } else {
                    goToNextNewLineOrSuperSpaceOrVariable();
                    this.currentToken = RobotTokenTypes.KEYWORD_DEFINITION;
                }
                if (isSuperSpaceOrNewline(this.position)) {
                    this.level.push(KEYWORD_DEFINITION);
                }
            } else if (KEYWORD_DEFINITION == state) {
                if (isSuperSpace(this.position)) {
                    skipWhitespace();
                    this.currentToken = RobotTokenTypes.WHITESPACE;
                } else if (lookAheadForLoop()) {
                    this.currentToken = RobotTokenTypes.RESERVED_WORD;
                    String reserved = getCurrentSequence().trim();
                    if (isConditionTaking(reserved)) {
                        // What follows IF / ELSE IF / WHILE is a condition, i.e.
                        // free-form text. It must not be tokenized as a keyword
                        // call, otherwise the IDE reports it as an undefined keyword.
                        if ("WHILE".equalsIgnoreCase(reserved)) {
                            // WHILE is followed by a condition and then loop options
                            // (limit=, on_limit=); all of them are part of the statement.
                            this.level.push(RESERVED_WORD_CONTENT);
                        } else {
                            // IF / ELSE IF: condition, then an optional inline keyword body
                            this.level.push(CONDITION);
                        }
                    } else if (takesArguments(reserved)) {
                        // RETURN / EXCEPT take plain argument cells
                        this.level.push(RESERVED_WORD_CONTENT);
                    }
                } else if (isVariable(this.position)) {
                    // Inline Python (${{ ... }}) is a value expression and can never
                    // be a variable definition target, even when it is the only cell
                    // on its line.
                    boolean inlinePython = isInlinePythonStart(this.position);
                    goToVariableEnd();
                    if (isTestTemplate){
                        this.currentToken = RobotTokenTypes.VARIABLE;

                    } else if (!inlinePython && isVariableDefinition(this.position)) {
//                        goToNextNewLineOrSuperSpace();
                        this.currentToken = RobotTokenTypes.VARIABLE_DEFINITION;
                        if (isVariableDefineByKeyword()) {
                            // "VAR  ${name}  value ...  scope=..." - the cells after the
                            // target are the value / options, not a keyword call.
                            this.level.push(RESERVED_WORD_CONTENT);
                        } else {
                            this.level.push(VARIABLE_DEFINITION);
                        }
                    } else {
                        this.currentToken = RobotTokenTypes.VARIABLE;
                        this.level.push(KEYWORD);
                        if (!isSuperSpaceOrNewline(this.position)) {
                            this.level.push(KEYWORD);
                        }
                    }
                } else {
                    skipNonWhitespace();
                    String word = getCurrentSequence();
                    if (this.keywordProvider.isSyntaxOfType(RobotTokenTypes.GHERKIN, word)) {
                        this.currentToken = RobotTokenTypes.GHERKIN;
                        this.level.push(GHERKIN);
                    } else {
                        goToNextNewLineOrSuperSpaceOrVariable();
                        word = getCurrentSequence();
                        if (this.keywordProvider.isSyntaxOfType(RobotTokenTypes.BRACKET_SETTING, word)) {
                            this.currentToken = RobotTokenTypes.BRACKET_SETTING;
                            if (this.keywordProvider.isSyntaxFollowedByKeyword(word)) {
                                if(word.contains("[Template]")){
                                    this.level.push(TEMPLATE_SYNTAX);
                                }else{
                                    this.level.push(SYNTAX);
                                }
                            } else if (this.keywordProvider.isSyntaxFollowedByVariableDefinition(word)) {
                                this.level.push(SETTINGS);
                            } else if (this.keywordProvider.isSyntaxFollowedByString(word)) {
                                this.level.push(IMPORT);
                            } else {
                                goToEndOfLine();
                                this.currentToken = RobotTokenTypes.ERROR;
                            }
                        } else if (isTestTemplate && parentState == TEST_CASES_HEADING){
                            this.currentToken = RobotTokenTypes.ARGUMENT;
                        }else {
                            this.currentToken = RobotTokenTypes.KEYWORD;
                            this.level.push(KEYWORD);
                            if (!isSuperSpaceOrNewline(this.position)) {
                                this.level.push(KEYWORD);
                            }
                        }
                    }
                }
            } else if (KEYWORD == state || IMPORT == state || VARIABLE_DEFINITION == state || SETTINGS == state) {
                if (isSuperSpace(this.position)) {
                    skipWhitespace();
                    this.currentToken = RobotTokenTypes.WHITESPACE;
                    if (KEYWORD == state && KEYWORD == parentState) {
                        this.level.pop();
                    }
                } else if (isEllipsis(this.position)) {
                    if (isOnlyWhitespaceToPreviousLine(this.position - 1)) {
                        // if the only thing before the ... is white space then it is the reserved word
                        goToNextNewLineOrSuperSpace();
                        this.currentToken = RobotTokenTypes.WHITESPACE;
                    } else {
                        // otherwise it is an argument that happens to be ...
                        goToNextNewLineOrSuperSpace();
                        this.currentToken = RobotTokenTypes.ARGUMENT;
                    }
                } else if (VARIABLE_DEFINITION == state && isVariableEnd(this.position - 1)) {
                    goToNextNewLineOrSuperSpace();
                    this.currentToken = RobotTokenTypes.WHITESPACE;
                } else {
                    if (VARIABLE_DEFINITION == state && KEYWORD_DEFINITION == parentState) {
                        // this is a variable assignment inside a keyword definition: "${var} =  some keyword  arg1  arg2"
                        // next token may be another variable or a keyword
                        if (isVariable(this.position)) {
                            // Inline Python (${{ ... }}) evaluates to a value, so it can
                            // never be a variable definition target. Tokenize it as a plain
                            // VARIABLE so the assignment is not seen as a second definition.
                            boolean inlinePython = isInlinePythonStart(this.position);
                            goToVariableEnd();
                            this.currentToken = inlinePython
                                    ? RobotTokenTypes.VARIABLE
                                    : RobotTokenTypes.VARIABLE_DEFINITION;
                        } else {
                            goToNextNewLineOrSuperSpace();
                            this.level.push(KEYWORD);
                            this.currentToken = RobotTokenTypes.KEYWORD;
                        }
                    } else if (isVariable(this.position)) {
                        goToVariableEnd();
                        // if we are in a bracket settings then it is variable definition rather than a variable
                        if (SETTINGS == state && isSuperSpacePrevious()) {
                            this.currentToken = RobotTokenTypes.VARIABLE_DEFINITION;
                        } else if(isVariableDefineByKeyword()){
                            this.currentToken = RobotTokenTypes.VARIABLE_DEFINITION;
                        } else {
                            this.currentToken = RobotTokenTypes.VARIABLE;
                        }
                    } else if (KEYWORD == state && KEYWORD == parentState) {
                        goToNextNewLineOrSuperSpaceOrVariable();
                        this.currentToken = RobotTokenTypes.KEYWORD;
                    } else if (KEYWORD == state && TEMPLATE_SYNTAX == parentState){
                        //if is start of a new line without super space -> new test case -> pop out to test case level
                        //if super space -> still in template -> argument
                        if(!isSuperSpacePrevious() && isOnlyWhitespaceToPreviousLine(this.position-1)){
                            this.level.pop();
                            int tempPosition = this.position;
                            goToLastNewLine();
                            while (position <= tempPosition){
                                advance();
                            }
                        }else{
                            goToNextNewLineOrSuperSpaceOrVariable();
                            this.currentToken = RobotTokenTypes.ARGUMENT;
                        }
                    } else {
                        goToNextNewLineOrSuperSpaceOrVariable();
                        this.currentToken = RobotTokenTypes.ARGUMENT;
                    }
                }
            } else if (SYNTAX == state|| TEMPLATE_SYNTAX == state) {
                if (isSuperSpace(this.position)) {
                    skipWhitespace();
                    this.currentToken = RobotTokenTypes.WHITESPACE;
                } else {
                    goToNextNewLineOrSuperSpace();
                    this.level.push(KEYWORD);
                    this.currentToken = RobotTokenTypes.KEYWORD;
                }
            } else if (CONDITION == state) {
                // Right after IF / ELSE IF / WHILE. The next cell is the condition.
                if (isSuperSpace(this.position)) {
                    // The separator between the marker and the condition.
                    skipWhitespace();
                    this.currentToken = RobotTokenTypes.WHITESPACE;
                } else if (isVariable(this.position)) {
                    goToVariableEnd();
                    this.currentToken = RobotTokenTypes.VARIABLE;
                    this.level.push(CONDITION_CONTENT);
                } else {
                    goToNextNewLineOrSuperSpaceOrVariable();
                    this.currentToken = RobotTokenTypes.ARGUMENT;
                    this.level.push(CONDITION_CONTENT);
                }
            } else if (CONDITION_CONTENT == state) {
                // Inside the condition cell. The condition is free-form text, so it
                // is emitted as an argument (or a variable) rather than a keyword.
                // Otherwise the IDE would try to resolve it as a keyword call and
                // report it as an undefined keyword.
                if (isSuperSpace(this.position)) {
                    // The condition cell ends here; what follows belongs to the
                    // statement (for inline IF) or to the next line.
                    this.level.pop();
                    this.level.pop();
                    skipWhitespace();
                    this.currentToken = RobotTokenTypes.WHITESPACE;
                } else if (isVariable(this.position)) {
                    goToVariableEnd();
                    this.currentToken = RobotTokenTypes.VARIABLE;
                } else {
                    goToNextNewLineOrSuperSpaceOrVariable();
                    this.currentToken = RobotTokenTypes.ARGUMENT;
                }
            } else if (RESERVED_WORD_CONTENT == state) {
                // Cells after a reserved word: RETURN / EXCEPT arguments, WHILE loop options
                // (limit=, on_limit=) and VAR value cells. They are arguments of the statement,
                // never a keyword call, otherwise they would be resolved as undefined keywords.
                if (isSuperSpace(this.position)) {
                    skipWhitespace();
                    this.currentToken = RobotTokenTypes.WHITESPACE;
                } else if (isEllipsis(this.position)) {
                    if (isOnlyWhitespaceToPreviousLine(this.position - 1)) {
                        // reserved "..." continuation marker
                        goToNextNewLineOrSuperSpace();
                        this.currentToken = RobotTokenTypes.WHITESPACE;
                    } else {
                        goToNextNewLineOrSuperSpace();
                        this.currentToken = RobotTokenTypes.ARGUMENT;
                    }
                } else if (isVariable(this.position)) {
                    goToVariableEnd();
                    this.currentToken = RobotTokenTypes.VARIABLE;
                } else {
                    goToNextNewLineOrSuperSpaceOrVariable();
                    this.currentToken = RobotTokenTypes.ARGUMENT;
                }
            } else if (GHERKIN == state) {
                this.level.pop();
                this.currentToken = RobotTokenTypes.WHITESPACE;
                this.position++;
            } else {
                throw new RuntimeException("Unknown State: " + state);
            }
        }
    }

    private String getCurrentSequence() {
        return this.buffer.subSequence(this.startOffset, this.position).toString();
    }

    private boolean isVariable(int position) {
        // inline Python evaluation: ${{ expression }}; the expression may contain its own
        // braces (e.g. dict literals), so it must be matched by brace depth
        if (isInlinePythonStart(position)) {
            return findInlinePythonEnd(position) > 0;
        }
        // potential start of variable
        if (isVariableStart(position)) {
            position += 2;
            // move number judgement in ResolveUtils
            // if (isNumber(position))
            //    return false;
            int count = 1;
            while (count > 0 && position < this.endOffset && position >= 0) {
                if (isVariableEnd(position)) {
                    count--;
                    if (count == 0) {
                        return true;
                    }
                }
                if (isVariableStart(position)) {
                    count++;
                    position += 2;
                }
                if (isSuperSpaceOrNewline(position)) {
                    return false;
                }
                position++;
            }
        }
        return false;
    }

    private boolean isVariableDefinition(int position) {
        return isSuperSpaceOrNewline(position) ||
                charAtEquals(position, '=') && isSuperSpaceOrNewline(position + 1) ||
                isSpace(position) && charAtEquals(position + 1, '=') && isSuperSpaceOrNewline(position + 2);
    }

    private boolean isComment(int position) {
        while (position < this.endOffset && (isWhitespace(position) || isNewLine(position))) {
            position++;
        }

        return charAtEquals(position, '#');
    }

    private boolean isInlinePythonStart(int position) {
        return charAtEquals(position, '$') &&
                charAtEquals(position + 1, '{') &&
                charAtEquals(position + 2, '{');
    }

    /**
     * Finds the end of an inline Python evaluation starting at the given position (pointing at the
     * opening '$'). Braces are counted so braces inside the expression (e.g. dictionary literals)
     * are handled correctly.
     *
     * @return the offset immediately after the closing braces, or -1 when unbalanced.
     */
    private int findInlinePythonEnd(int position) {
        int depth = 0;
        int current = position + 1;
        while (current < this.endOffset) {
            if (charAtEquals(current, '{')) {
                depth++;
            } else if (charAtEquals(current, '}')) {
                depth--;
                if (depth == 0) {
                    return current + 1;
                }
            }
            current++;
        }
        return -1;
    }

    private boolean isVariableStart(int position) {
        return (charAtEquals(position, '$') ||
                charAtEquals(position, '@') ||
                charAtEquals(position, '%') ||
                charAtEquals(position, '&')) && charAtEquals(position + 1, '{');
    }

    private boolean isVariableEnd(int position) {
        return charAtEquals(position, '}');
    }

    private boolean isNewLine(int position) {
        return charAtEquals(position, '\n');
    }

    private boolean isSpace(int position) {
        return charAtEquals(position, ' ');
    }

    private boolean isTab(int position) {
        return charAtEquals(position, '\t');
    }

    private boolean isHeading(int position) {
        return charAtEquals(position, '*') &&
                charAtEquals(position + 1, '*') &&
                charAtEquals(position + 2, '*') &&
                isSpace(position + 3);
    }

    private boolean isEllipsis(int position) {
        while (position < this.endOffset && (isWhitespace(position) || isNewLine(position))) {
            position++;
        }
        // support "..." in FOR loop body that begin with "\"
        //TODO: should there be superspace before "\"?
        if (isBackslash(position)) {
            position++;
            // between "\" and "...", at least one superspace
            if (!isSuperSpace(position)) {
                return false;
            }
            while (position < this.endOffset && (isWhitespace(position) || isNewLine(position))) {
                position++;
            }
        }
        return charAtEquals(position, '.') &&
                charAtEquals(position + 1, '.') &&
                charAtEquals(position + 2, '.') &&
                isSuperSpaceOrNewline(position + 3);
    }

    private boolean isOnlyWhitespaceToPreviousLine(int position) {
        // support "..." in FOR loop body that begin with "\"
        boolean have_backslash = false;
        while (position >= 0 && !isNewLine(position)) {
            if (!isWhitespace(position) && !isBackslash((position))) {
                return false;
            }
            if (isBackslash(position)) {
                if (have_backslash || !isSuperSpace(position+1)) {
                    return false;
                }
                have_backslash = true;
            }
            //TODO: should there be superspace before "\"?
            position--;
        }
        return true;
    }

    private boolean isSuperSpacePrevious() {
        int position = this.startOffset - 1;
        while (position >= 0 && !isWhitespace(position)) {
            if (!isWhitespace(position)) {
                return false;
            }
            position--;
        }
        return true;
    }

    private boolean isSuperSpace(int position) {
        return isSpace(position) && isSpace(position + 1) ||
                isSpace(position) && isTab(position + 1) ||
                isTab(position);
    }

    private boolean isSuperSpaceOrNewline(int position) {
        return isSuperSpace(position) || isNewLine(position);
    }

    private boolean isImport(String nextWord) {
        return this.keywordProvider.isSyntaxOfType(RobotTokenTypes.IMPORT, nextWord);
    }

    private void goToEndOfLine() {
        while (this.position < this.endOffset && !isNewLine(this.position)) {
            this.position++;
        }
    }

    @Override
    public int getState() {
        return toState(this.level);
    }

    public int peekState() {
        return this.level.isEmpty() ? NONE : this.level.peek();
    }

    @Nullable
    @Override
    public IElementType getTokenType() {
        return this.currentToken;
    }

    @Override
    public int getTokenStart() {
        return this.startOffset;
    }

    @Override
    public int getTokenEnd() {
        return this.position;
    }

    @NotNull
    @Override
    public CharSequence getBufferSequence() {
        return this.buffer;
    }

    @Override
    public int getBufferEnd() {
        return this.endOffset;
    }

    private void goToNextNewLineOrSuperSpace() {
        while (this.position < this.endOffset && !isSuperSpaceOrNewline(this.position)) {
            this.position++;
        }
    }

    private void goToLastNewLine() {
        while (this.position > 0 && !isNewLine(this.position)) {
            this.position--;
        }
    }

    private void goToNextNewLineOrSuperSpaceOrVariable() {
        while (this.position < this.endOffset && !isSuperSpaceOrNewline(this.position) && !isVariable(this.position)) {
            this.position++;
        }
    }

    private void goToVariableEnd() {
        if (isInlinePythonStart(this.position)) {
            int end = findInlinePythonEnd(this.position);
            if (end > 0) {
                this.position = end;
                return;
            }
        }
        // TODO: make better for nested variables
        // this only works currently because it is always wrapped in an isVariable(position) call
        // so we can safely assume that we are at the beginning of a balanced set of { and }
        int count = 0;
        if (isVariableStart(this.position)) {
            count++;
            this.position++;
        }
        while (this.position < this.endOffset && count > 0) {
            if (isVariableStart(this.position)) {
                count++;
            } else if (isVariableEnd(this.position)) {
                count--;
            }
            this.position++;
        }
    }

    private void skipNonWhitespace() {
        while (this.position < this.endOffset && !isWhitespace(this.position) && !isNewLine(this.position)) {
            this.position++;
        }
    }

    private void skipWhitespace() {
        while (this.position < this.endOffset && isWhitespace(this.position)) {
            this.position++;
        }
    }

    private boolean isVariableDefineByKeyword(){
        String patternString = "^((Set( .*)? variable){1}|(VAR){1}).*";

        try{
            if(this.position > 12 ){
                int counter = this.position - 1;
                while(counter != 0 && !isNewLine(counter)){
                    counter --;
                }
                String line = this.buffer.subSequence(counter, this.position).toString();

                if( Pattern.compile(patternString).matcher(line.trim()).matches()){
                    return true;
                }
            }
            return false;
        }catch (Exception e){
            return false;
        }
    }

    private boolean charAtEquals(int position, char c) {
        return position < this.endOffset && this.buffer.charAt(position) == c;
    }

    private boolean isWhitespace(int position) {
        return position < this.endOffset && !isNewLine(position) && Character.isWhitespace(this.buffer.charAt(position));
    }

    private boolean isNumber(int position) {
        return position < this.endOffset && (Character.isDigit(this.buffer.charAt(position)) || this.buffer.charAt(position) == '-');
    }

    private static final Pattern FOR_PATTERN = Pattern.compile(
            "(?:: ?)?FOR\\b|\\\\|END\\b|IF\\b|ELSE IF\\b|ELSE\\b|IN\\b|IN RANGE\\b|"
                    + "IN ENUMERATE\\b|IN ZIP\\b|WHILE\\b|TRY\\b|EXCEPT\\b|FINALLY\\b|GROUP\\b|"
                    + "BREAK\\b|CONTINUE\\b|RETURN\\b|VAR\\b"
    );

    /**
     * Reserved words that are followed by a condition instead of a keyword call.
     *
     * @param word the reserved word as written in the file.
     * @return true when the word takes a condition.
     */
    private static boolean isConditionTaking(@NotNull String word) {
        String normalized = word.trim().toUpperCase(java.util.Locale.ROOT);
        return "IF".equals(normalized) || "ELSE IF".equals(normalized) || "WHILE".equals(normalized);
    }

    /**
     * Reserved words that are followed by plain argument cells (not a keyword call and not an
     * inline keyword body).
     *
     * @param word the reserved word as written in the file.
     * @return true for RETURN / EXCEPT.
     */
    private static boolean takesArguments(@NotNull String word) {
        String normalized = word.trim().toUpperCase(java.util.Locale.ROOT);
        return "RETURN".equals(normalized) || "EXCEPT".equals(normalized);
    }
    private boolean lookAheadForLoop() {
        int p = this.position;
        goToNextNewLineOrSuperSpace();
        if (FOR_PATTERN.matcher(this.buffer.subSequence(this.startOffset, this.position)).matches()) {
            return true;
        } else {
            this.position = p;
            return false;
        }
    }

    private boolean isBackslash(int position) {
        return position < this.endOffset && this.buffer.charAt(position) == '\\';
    }
}
