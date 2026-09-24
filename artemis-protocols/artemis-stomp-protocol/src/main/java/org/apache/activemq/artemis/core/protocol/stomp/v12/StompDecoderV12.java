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
package org.apache.activemq.artemis.core.protocol.stomp.v12;

import static org.apache.activemq.artemis.core.protocol.stomp.ActiveMQStompProtocolMessageBundle.BUNDLE;

import org.apache.activemq.artemis.core.protocol.stomp.ActiveMQStompException;
import org.apache.activemq.artemis.core.protocol.stomp.StompDecoder;
import org.apache.activemq.artemis.core.protocol.stomp.Stomp;
import org.apache.activemq.artemis.core.protocol.stomp.v11.StompDecoderV11;

public class StompDecoderV12 extends StompDecoderV11 {

   protected boolean nextEOLChar = false;

   public StompDecoderV12(StompFrameHandlerV12 handler) {
      super(handler);

      //1.2 allows '\r\n'
      eolLen = 2;
   }

   @Override
   public void init() {
      super.init();
      nextEOLChar = false;
   }

   @Override
   protected void checkEol() throws ActiveMQStompException {
      //either \n or \r\n
      if (accumulationBuffer[readerIndex - 2] == NEW_LINE) {
         readerIndex--;
      } else if (accumulationBuffer[readerIndex - 2] != CR) {
         throwInvalid();
      } else if (accumulationBuffer[readerIndex - 1] != NEW_LINE) {
         throwInvalid();
      }
   }

   @Override
   public void init(StompDecoder decoder) {
      this.writerIndex = decoder.writerIndex;
      this.accumulationBuffer = decoder.accumulationBuffer;
      this.readerIndex = decoder.readerIndex;
      this.command = decoder.command;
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
            case LN: {
               if (isEscaping) {
                  holder.append(NEW_LINE);
                  isEscaping = false;
               } else {
                  holder.append(b);
               }
               break;
            }
            case RT: {
               if (isEscaping) {
                  holder.append(CR);
                  isEscaping = false;
               } else {
                  holder.append(b);
               }
               break;
            }
            case CR: {
               if (nextEOLChar) {
                  throw BUNDLE.invalidTwoCRs().setHandler(handler);
               }
               nextEOLChar = true;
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
            case NEW_LINE: {
               nextEOLChar = false;
               if (whiteSpaceOnly) {
                  // Headers are terminated by a blank line
                  readingHeaders = false;
                  break outer;
               }

               String headerValue = holder.getString();
               holder.reset();

               if (!headers.containsKey(headerName)) {
                  headers.put(headerName, headerValue);
               }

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
}
