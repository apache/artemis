/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.activemq.artemis.core.protocol.stomp.v11;

import org.apache.activemq.artemis.core.protocol.stomp.ActiveMQStompException;
import org.apache.activemq.artemis.core.protocol.stomp.SimpleBytes;
import org.apache.activemq.artemis.core.protocol.stomp.Stomp;
import org.apache.activemq.artemis.core.protocol.stomp.StompDecoder;

import static org.apache.activemq.artemis.core.protocol.stomp.ActiveMQStompProtocolMessageBundle.BUNDLE;

public class StompDecoderV11 extends StompDecoder {

   protected static final char ESC_CHAR = '\\';

   protected boolean isEscaping = false;
   protected final SimpleBytes holder;

   public StompDecoderV11(StompFrameHandlerV11 handler) {
      super(handler);
      // a header name or value can never exceed the largest frame that will be accepted
      holder = new SimpleBytes(getCurrentMaxFrameSize());
   }

   @Override
   public void init(StompDecoder decoder) {
      this.writerIndex = decoder.writerIndex;
      this.accumulationBuffer = decoder.accumulationBuffer;
      this.readerIndex = decoder.readerIndex;
      this.command = decoder.command;
   }

   @Override
   public void init() {
      super.init();
      isEscaping = false;
      holder.reset();
   }

   @Override
   protected boolean parseCommand() throws ActiveMQStompException {
      int offset = 0;
      boolean nextChar = false;

      //check for ping
      // Some badly behaved STOMP clients add a \n *after* the terminating NUL char at the end of the
      // STOMP frame this can manifest as an extra \n at the beginning when the
      // next STOMP frame is read - we need to deal with this.
      // Besides, Stomp 1.2 allows for extra EOLs after NULL (i.e.
      // either "[\r]\n"s or "\n"s)
      while (true) {
         if (accumulationBuffer[offset] == NEW_LINE) {
            //client ping
            nextChar = false;
         } else if (accumulationBuffer[offset] == CR) {
            if (nextChar) {
               throw BUNDLE.invalidTwoCRs().setHandler(handler);
            }
            nextChar = true;
         } else {
            break;
         }
         offset++;
         if (offset == writerIndex) {
            // hold back a trailing CR, it is still waiting to be paired with its LF by the next read
            discardConsumedEOLs(nextChar ? offset - 1 : offset);
            return false; //no more bytes
         }
      }

      if (nextChar) {
         throw BUNDLE.badCRs().setHandler(handler);
      }

      //if some EOLs have been processed, drop those bytes before parsing command
      discardConsumedEOLs(offset);
      offset = 0;

      if (writerIndex < 4) {
         // Need at least four bytes to identify the command
         // - up to 3 bytes for the command name + potentially another byte for a leading \n
         return false;
      }

      byte b = accumulationBuffer[offset];

      switch (b) {
         case A: {
            if (accumulationBuffer[offset + 1] == StompDecoder.B) {
               if (!tryIncrementReaderIndex(offset + COMMAND_ABORT_LENGTH + eolLen)) {
                  return false;
               }

               // ABORT
               command = COMMAND_ABORT;
            } else {
               if (!tryIncrementReaderIndex(offset + COMMAND_ACK_LENGTH + eolLen)) {
                  return false;
               }

               // ACK
               command = COMMAND_ACK;
            }
            break;
         }
         case B: {
            if (!tryIncrementReaderIndex(offset + COMMAND_BEGIN_LENGTH + eolLen)) {
               return false;
            }

            // BEGIN
            command = COMMAND_BEGIN;

            break;
         }
         case C: {
            if (accumulationBuffer[offset + 2] == M) {
               if (!tryIncrementReaderIndex(offset + COMMAND_COMMIT_LENGTH + eolLen)) {
                  return false;
               }

               // COMMIT
               command = COMMAND_COMMIT;
            } else if (accumulationBuffer[offset + 7] == E) {
               if (!tryIncrementReaderIndex(offset + COMMAND_CONNECTED_LENGTH + eolLen)) {
                  return false;
               }

               // CONNECTED
               command = COMMAND_CONNECTED;
            } else {
               if (!tryIncrementReaderIndex(offset + COMMAND_CONNECT_LENGTH + eolLen)) {
                  return false;
               }

               // CONNECT
               command = COMMAND_CONNECT;
            }
            break;
         }
         case D: {
            if (!tryIncrementReaderIndex(offset + COMMAND_DISCONNECT_LENGTH + eolLen)) {
               return false;
            }

            // DISCONNECT
            command = COMMAND_DISCONNECT;

            break;
         }
         case R: {
            if (!tryIncrementReaderIndex(offset + COMMAND_RECEIPT_LENGTH + eolLen)) {
               return false;
            }

            // RECEIPT
            command = COMMAND_RECEIPT;

            break;
         }
         case E: {
            if (!tryIncrementReaderIndex(offset + COMMAND_ERROR_LENGTH + eolLen)) {
               return false;
            }

            // ERROR
            command = COMMAND_ERROR;

            break;
         }
         case M: {
            if (!tryIncrementReaderIndex(offset + COMMAND_MESSAGE_LENGTH + eolLen)) {
               return false;
            }

            // MESSAGE
            command = COMMAND_MESSAGE;

            break;
         }
         case S: {
            if (accumulationBuffer[offset + 1] == E) {
               if (!tryIncrementReaderIndex(offset + COMMAND_SEND_LENGTH + eolLen)) {
                  return false;
               }

               // SEND
               command = COMMAND_SEND;
            } else if (accumulationBuffer[offset + 1] == U) {
               if (!tryIncrementReaderIndex(offset + COMMAND_SUBSCRIBE_LENGTH + eolLen)) {
                  return false;
               }

               // SUBSCRIBE
               command = COMMAND_SUBSCRIBE;
            } else {
               if (!tryIncrementReaderIndex(offset + COMMAND_STOMP_LENGTH + eolLen)) {
                  return false;
               }

               // SUBSCRIBE
               command = COMMAND_STOMP;
            }
            break;
         }
         case U: {
            if (!tryIncrementReaderIndex(offset + COMMAND_UNSUBSCRIBE_LENGTH + eolLen)) {
               return false;
            }

            // UNSUBSCRIBE
            command = COMMAND_UNSUBSCRIBE;

            break;
         }
         case N: {
            if (!tryIncrementReaderIndex(offset + COMMAND_NACK_LENGTH + eolLen)) {
               return false;
            }
            //NACK
            command = COMMAND_NACK;
            break;
         }
         default: {
            throwInvalid();
         }
      }

      checkEol();

      return true;
   }

   protected void checkEol() throws ActiveMQStompException {
      if (accumulationBuffer[readerIndex - 1] != NEW_LINE) {
         throwInvalid();
      }
   }

   protected void throwUndefinedEscape(byte b) throws ActiveMQStompException {
      ActiveMQStompException error = BUNDLE.undefinedEscapeSequence(new String(new char[]{ESC_CHAR, (char) b})).setHandler(handler);
      error.setCode(ActiveMQStompException.UNDEFINED_ESCAPE);
      throw error;
   }

   @Override
   protected boolean parseHeaders() throws ActiveMQStompException {

   outer:
      while (true) {
         byte b = accumulationBuffer[incrementReaderIndex()];

         switch (b) {
            //escaping
            case ESC_CHAR: {
               if (isEscaping) {
                  //this is a backslash
                  holder.append(b);
                  isEscaping = false;
               } else {
                  //begin escaping
                  isEscaping = true;
               }
               break;
            }
            case HEADER_SEPARATOR: {
               if (inHeaderName) {
                  headerName = holder.getString();

                  holder.reset();

                  inHeaderName = false;

                  headerValueWhitespace = true;
               }

               whiteSpaceOnly = false;

               break;
            }
            case StompDecoder.LN: {
               if (isEscaping) {
                  holder.append(StompDecoder.NEW_LINE);
                  isEscaping = false;
               } else {
                  holder.append(b);
               }
               break;
            }
            case StompDecoder.c: {
               if (isEscaping) {
                  holder.append(StompDecoder.HEADER_SEPARATOR);
                  isEscaping = false;
               } else {
                  holder.append(b);
               }
               break;
            }
            case StompDecoder.NEW_LINE: {
               if (whiteSpaceOnly) {
                  // Headers are terminated by a blank line
                  readingHeaders = false;

                  break outer;
               }

               String headerValue = holder.getString();
               holder.reset();

               headers.put(headerName, headerValue);

               handleContentLength(headerName, headerValue);

               if (headerName.equals(Stomp.Headers.CONTENT_TYPE)) {
                  contentType = headerValue;
               }

               whiteSpaceOnly = true;

               inHeaderName = true;

               headerValueWhitespace = false;

               break;
            }
            default: {
               whiteSpaceOnly = false;

               headerValueWhitespace = false;

               if (isEscaping) {
                  throwUndefinedEscape(b);
               }
               holder.append(b);
            }
         }
         if (readerIndex == writerIndex) {
            // Run out of data
            return false;
         }
      }
      return true;
   }

   /**
    * Unlike 1.0, bytes are tolerated between the end of a content-length delimited body and the frame's terminating
    * NUL, so scan for the terminator rather than assuming it comes immediately after the body.
    */
   @Override
   protected void consumeBodyTerminator() throws ActiveMQStompException {
      while (readerIndex < writerIndex) {
         if (accumulationBuffer[incrementReaderIndex()] == 0) {
            break;
         }
      }
   }
}
