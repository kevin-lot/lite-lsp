// Imported from github.com/JetBrains/intellij-community at 07e76a69869d by tools/import_groovy.py (Apache 2.0, see groovy/THIRD_PARTY_LICENSE-intellij-community.txt). Do not edit.
// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package me.kevinlot.lite.groovy.upstream.lexer;

import com.intellij.psi.tree.IElementType;

import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.DOLLAR_SLASHY_BEGIN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.DOLLAR_SLASHY_CONTENT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.DOLLAR_SLASHY_END;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.DOLLAR_SLASHY_LITERAL;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.GSTRING_BEGIN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.GSTRING_CONTENT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.GSTRING_END;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.IDENTIFIER;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_ABSTRACT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_AS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_ASSERT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_BOOLEAN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_BREAK;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_BYTE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_CASE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_CATCH;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_CHAR;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_CLASS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_CONTINUE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_DEF;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_DEFAULT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_DO;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_DOUBLE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_ELSE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_ENUM;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_EXTENDS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_FALSE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_FINAL;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_FINALLY;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_FLOAT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_FOR;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_IF;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_IMPLEMENTS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_IMPORT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_IN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_INSTANCEOF;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_INT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_INTERFACE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_LONG;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_MODULE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_NATIVE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_NEW;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_NON_SEALED;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_NULL;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_PACKAGE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_PERMITS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_PRIVATE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_PROTECTED;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_PUBLIC;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_RECORD;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_RETURN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_SEALED;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_SHORT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_STATIC;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_STRICTFP;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_SUPER;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_SWITCH;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_SYNCHRONIZED;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_THIS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_THROW;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_THROWS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_TRAIT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_TRANSIENT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_TRUE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_TRY;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_VAL;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_VAR;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_VOID;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_VOLATILE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_WHILE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.KW_YIELD;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.ML_COMMENT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.NL;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.NUM_BIG_DECIMAL;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.NUM_BIG_INT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.NUM_DOUBLE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.NUM_FLOAT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.NUM_INT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.NUM_LONG;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.SH_COMMENT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.SLASHY_BEGIN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.SLASHY_CONTENT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.SLASHY_END;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.SLASHY_LITERAL;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.SL_COMMENT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_ARROW;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_AT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_BAND;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_BAND_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_BNOT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_BOR;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_BOR_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_COLON;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_COMMA;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_COMPARE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_DEC;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_DIV;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_DIV_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_DOLLAR;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_DOT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_ELLIPSIS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_ELVIS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_EQ;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_GE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_GT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_IMPL;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_INC;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_LAND;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_LBRACE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_LBRACK;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_LE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_LOR;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_LPAREN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_LSH_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_LT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_METHOD_CLOSURE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_MINUS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_MINUS_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_NEQ;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_NOT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_NOT_IN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_NOT_INSTANCEOF;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_PLUS;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_PLUS_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_POW;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_POW_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_Q;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_RANGE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_RANGE_BOTH_OPEN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_RANGE_LEFT_OPEN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_RANGE_RIGHT_OPEN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_RBRACE;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_RBRACK;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_REGEX_FIND;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_REGEX_MATCH;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_REM;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_REM_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_RPAREN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_RSHU_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_RSH_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_SAFE_CHAIN_DOT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_SAFE_DOT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_SEMI;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_SPREAD_DOT;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_STAR;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_STAR_ASSIGN;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_WRONG;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_XOR;
import static me.kevinlot.lite.groovy.upstream.psi.GroovyElementTypes.T_XOR_ASSIGN;

/**
 * Interface that contains all tokens returned by GroovyLexer
 */
public interface GroovyTokenTypes {
  // Lite: a GroovyDoc comment, one token
  IElementType mDOC_COMMENT = new GroovyElementType("GROOVY_DOC_COMMENT");

  /**
   * Wrong token. Use for debug needs
   */
  IElementType mWRONG = T_WRONG;

  /* **************************************************************************************************
 *  Whitespaces & NewLines
 * ****************************************************************************************************/

  IElementType mNLS = NL;

  /* **************************************************************************************************
 *  Comments
 * ****************************************************************************************************/

  IElementType mSH_COMMENT = SH_COMMENT;
  IElementType mSL_COMMENT = SL_COMMENT;
  IElementType mML_COMMENT = ML_COMMENT;

  /* **************************************************************************************************
 *  Identifiers
 * ****************************************************************************************************/

  IElementType mIDENT = IDENTIFIER;

  /* **************************************************************************************************
 *  Integers & floats
 * ****************************************************************************************************/

  IElementType mNUM_INT = NUM_INT;
  IElementType mNUM_LONG = NUM_LONG;
  IElementType mNUM_BIG_INT = NUM_BIG_INT;
  IElementType mNUM_BIG_DECIMAL = NUM_BIG_DECIMAL;
  IElementType mNUM_FLOAT = NUM_FLOAT;
  IElementType mNUM_DOUBLE = NUM_DOUBLE;

  /* **************************************************************************************************
 *  Strings & regular expressions
 * ****************************************************************************************************/

  IElementType mGSTRING_BEGIN = GSTRING_BEGIN;
  IElementType mGSTRING_CONTENT = GSTRING_CONTENT;
  IElementType mGSTRING_END = GSTRING_END;

  IElementType mREGEX_BEGIN = SLASHY_BEGIN;
  IElementType mREGEX_CONTENT = SLASHY_CONTENT;
  IElementType mREGEX_END = SLASHY_END;
  IElementType mREGEX_LITERAL = SLASHY_LITERAL;

  IElementType mDOLLAR_SLASH_REGEX_BEGIN = DOLLAR_SLASHY_BEGIN;
  IElementType mDOLLAR_SLASH_REGEX_CONTENT = DOLLAR_SLASHY_CONTENT;
  IElementType mDOLLAR_SLASH_REGEX_END = DOLLAR_SLASHY_END;
  IElementType mDOLLAR_SLASH_REGEX_LITERAL = DOLLAR_SLASHY_LITERAL;


  /* **************************************************************************************************
 *  Common tokens: operators, braces etc.
 * ****************************************************************************************************/

  IElementType mQUESTION = T_Q;
  IElementType mDIV = T_DIV;
  IElementType mDIV_ASSIGN = T_DIV_ASSIGN;
  IElementType mLPAREN = T_LPAREN;
  IElementType mRPAREN = T_RPAREN;
  IElementType mLBRACK = T_LBRACK;
  IElementType mRBRACK = T_RBRACK;
  IElementType mLCURLY = T_LBRACE;
  IElementType mRCURLY = T_RBRACE;
  IElementType mCOLON = T_COLON;
  IElementType mCOMMA = T_COMMA;
  IElementType mDOT = T_DOT;
  IElementType mASSIGN = T_ASSIGN;
  IElementType mCOMPARE_TO = T_COMPARE;
  IElementType mEQUAL = T_EQ;
  IElementType mLNOT = T_NOT;
  IElementType mELVIS = T_ELVIS;
  IElementType mBNOT = T_BNOT;
  IElementType mNOT_EQUAL = T_NEQ;
  IElementType mPLUS = T_PLUS;
  IElementType mPLUS_ASSIGN = T_PLUS_ASSIGN;
  IElementType mINC = T_INC;
  IElementType mMINUS = T_MINUS;
  IElementType mMINUS_ASSIGN = T_MINUS_ASSIGN;
  IElementType mDEC = T_DEC;
  IElementType mSTAR = T_STAR;
  IElementType mSTAR_ASSIGN = T_STAR_ASSIGN;
  IElementType mMOD = T_REM;
  IElementType mMOD_ASSIGN = T_REM_ASSIGN;
  IElementType mBSR_ASSIGN = T_RSHU_ASSIGN;
  IElementType mSR_ASSIGN = T_RSH_ASSIGN;
  IElementType mGE = T_GE;
  IElementType mGT = T_GT;
  IElementType mSL_ASSIGN = T_LSH_ASSIGN;
  IElementType mLE = T_LE;
  IElementType mLT = T_LT;
  IElementType mBXOR = T_XOR;
  IElementType mBXOR_ASSIGN = T_XOR_ASSIGN;
  IElementType mBOR = T_BOR;
  IElementType mBOR_ASSIGN = T_BOR_ASSIGN;
  IElementType mLOR = T_LOR;
  IElementType mIMPL = T_IMPL;
  IElementType mBAND = T_BAND;
  IElementType mBAND_ASSIGN = T_BAND_ASSIGN;
  IElementType mLAND = T_LAND;
  IElementType mSEMI = T_SEMI;
  IElementType mDOLLAR = T_DOLLAR;
  IElementType mRANGE_INCLUSIVE = T_RANGE;
  IElementType mRANGE_EXCLUSIVE_LEFT = T_RANGE_LEFT_OPEN;
  IElementType mRANGE_EXCLUSIVE_RIGHT = T_RANGE_RIGHT_OPEN;
  IElementType mRANGE_EXCLUSIVE_BOTH = T_RANGE_BOTH_OPEN;
  IElementType mTRIPLE_DOT = T_ELLIPSIS;
  IElementType mSPREAD_DOT = T_SPREAD_DOT;
  IElementType mOPTIONAL_DOT = T_SAFE_DOT;
  IElementType mOPTIONAL_CHAIN_DOT = T_SAFE_CHAIN_DOT;
  IElementType mMEMBER_POINTER = T_METHOD_CLOSURE;
  IElementType mREGEX_FIND = T_REGEX_FIND;
  IElementType mREGEX_MATCH = T_REGEX_MATCH;
  IElementType mSTAR_STAR = T_POW;
  IElementType mSTAR_STAR_ASSIGN = T_POW_ASSIGN;
  IElementType mCLOSABLE_BLOCK_OP = T_ARROW;
  IElementType mAT = T_AT;

  /* **************************************************************************************************
 *  Keywords (in alphabetic order)
 * ****************************************************************************************************/

  IElementType kABSTRACT = KW_ABSTRACT;
  IElementType kAS = KW_AS;
  IElementType kASSERT = KW_ASSERT;
  IElementType kBOOLEAN = KW_BOOLEAN;
  IElementType kBREAK = KW_BREAK;
  IElementType kBYTE = KW_BYTE;
  IElementType kCASE = KW_CASE;
  IElementType kCATCH = KW_CATCH;
  IElementType kCHAR = KW_CHAR;
  IElementType kCLASS = KW_CLASS;
  IElementType kCONTINUE = KW_CONTINUE;
  IElementType kDEF = KW_DEF;
  IElementType kVAR = KW_VAR;
  IElementType kVAL = KW_VAL;
  IElementType kDEFAULT = KW_DEFAULT;
  IElementType kDO = KW_DO;
  IElementType kDOUBLE = KW_DOUBLE;
  IElementType kELSE = KW_ELSE;
  IElementType kEXTENDS = KW_EXTENDS;
  IElementType kENUM = KW_ENUM;
  IElementType kFALSE = KW_FALSE;
  IElementType kFINAL = KW_FINAL;
  IElementType kFLOAT = KW_FLOAT;
  IElementType kFOR = KW_FOR;
  IElementType kFINALLY = KW_FINALLY;
  IElementType kIF = KW_IF;
  IElementType kIMPLEMENTS = KW_IMPLEMENTS;
  IElementType kIMPORT = KW_IMPORT;
  IElementType kIN = KW_IN;
  IElementType kINSTANCEOF = KW_INSTANCEOF;
  IElementType kINT = KW_INT;
  IElementType kINTERFACE = KW_INTERFACE;
  IElementType kLONG = KW_LONG;
  IElementType kMODULE = KW_MODULE;
  IElementType kNATIVE = KW_NATIVE;
  IElementType kNEW = KW_NEW;
  IElementType kNON_SEALED = KW_NON_SEALED;
  IElementType kNOT_IN = T_NOT_IN;
  IElementType kNOT_INSTANCEOF = T_NOT_INSTANCEOF;
  IElementType kNULL = KW_NULL;
  IElementType kPACKAGE = KW_PACKAGE;
  IElementType kPERMITS = KW_PERMITS;
  IElementType kPRIVATE = KW_PRIVATE;
  IElementType kPROTECTED = KW_PROTECTED;
  IElementType kPUBLIC = KW_PUBLIC;
  IElementType kRETURN = KW_RETURN;
  IElementType kRECORD = KW_RECORD;
  IElementType kSEALED = KW_SEALED;
  IElementType kSHORT = KW_SHORT;
  IElementType kSTATIC = KW_STATIC;
  IElementType kSTRICTFP = KW_STRICTFP;
  IElementType kSUPER = KW_SUPER;
  IElementType kSWITCH = KW_SWITCH;
  IElementType kSYNCHRONIZED = KW_SYNCHRONIZED;
  IElementType kTHIS = KW_THIS;
  IElementType kTHROW = KW_THROW;
  IElementType kTHROWS = KW_THROWS;
  IElementType kTRAIT = KW_TRAIT;
  IElementType kTRANSIENT = KW_TRANSIENT;
  IElementType kTRUE = KW_TRUE;
  IElementType kTRY = KW_TRY;
  IElementType kVOID = KW_VOID;
  IElementType kVOLATILE = KW_VOLATILE;
  IElementType kWHILE = KW_WHILE;
  IElementType kYIELD = KW_YIELD;
}
