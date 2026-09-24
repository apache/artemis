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
package org.apache.activemq.artemis.core.protocol.stomp;

import java.util.HashMap;
import java.util.Map;

import io.netty.buffer.ByteBufAllocator;
import org.apache.activemq.artemis.api.core.ActiveMQBuffer;

import static org.apache.activemq.artemis.core.protocol.stomp.ActiveMQStompProtocolMessageBundle.BUNDLE;

public class StompDecoder {

   public static final boolean TRIM_LEADING_HEADER_VALUE_WHITESPACE = true;

   public static final String COMMAND_ABORT = Stomp.Commands.ABORT;

   public static final int COMMAND_ABORT_LENGTH = COMMAND_ABORT.length();

   public static final String COMMAND_ACK = Stomp.Commands.ACK;

   public static final int COMMAND_ACK_LENGTH = COMMAND_ACK.length();

   public static final String COMMAND_NACK = Stomp.Commands.NACK;

   public static final int COMMAND_NACK_LENGTH = COMMAND_NACK.length();

   public static final String COMMAND_BEGIN = Stomp.Commands.BEGIN;

   public static final int COMMAND_BEGIN_LENGTH = COMMAND_BEGIN.length();

   public static final String COMMAND_COMMIT = Stomp.Commands.COMMIT;

   public static final int COMMAND_COMMIT_LENGTH = COMMAND_COMMIT.length();

   public static final String COMMAND_CONNECT = Stomp.Commands.CONNECT;

   public static final int COMMAND_CONNECT_LENGTH = COMMAND_CONNECT.length();

   public static final String COMMAND_DISCONNECT = Stomp.Commands.DISCONNECT;

   public static final int COMMAND_DISCONNECT_LENGTH = COMMAND_DISCONNECT.length();

   public static final String COMMAND_SEND = Stomp.Commands.SEND;

   public static final int COMMAND_SEND_LENGTH = COMMAND_SEND.length();

   public static final String COMMAND_STOMP = Stomp.Commands.STOMP;

   public static final int COMMAND_STOMP_LENGTH = COMMAND_STOMP.length();

   public static final String COMMAND_SUBSCRIBE = Stomp.Commands.SUBSCRIBE;

   public static final int COMMAND_SUBSCRIBE_LENGTH = COMMAND_SUBSCRIBE.length();

   public static final String COMMAND_UNSUBSCRIBE = Stomp.Commands.UNSUBSCRIBE;

   public static final int COMMAND_UNSUBSCRIBE_LENGTH = COMMAND_UNSUBSCRIBE.length();

   public static final String COMMAND_CONNECTED = Stomp.Responses.CONNECTED;

   public static final int COMMAND_CONNECTED_LENGTH = COMMAND_CONNECTED.length();

   public static final String COMMAND_MESSAGE = Stomp.Responses.MESSAGE;

   public static final int COMMAND_MESSAGE_LENGTH = COMMAND_MESSAGE.length();

   public static final String COMMAND_ERROR = Stomp.Responses.ERROR;

   public static final int COMMAND_ERROR_LENGTH = COMMAND_ERROR.length();

   public static final String COMMAND_RECEIPT = Stomp.Responses.RECEIPT;

   public static final int COMMAND_RECEIPT_LENGTH = COMMAND_RECEIPT.length();

   public static final byte A = (byte) 'A';

   public static final byte B = (byte) 'B';

   public static final byte C = (byte) 'C';

   public static final byte c = (byte) 'c';

   public static final byte D = (byte) 'D';

   public static final byte E = (byte) 'E';

   public static final byte T = (byte) 'T';

   public static final byte M = (byte) 'M';

   public static final byte S = (byte) 'S';

   public static final byte R = (byte) 'R';

   public static final byte U = (byte) 'U';

   public static final byte N = (byte) 'N';

   public static final byte LN = (byte) 'n';

   public static final byte RT = (byte) 'r';

   public static final byte HEADER_SEPARATOR = (byte) ':';

   public static final byte NEW_LINE = (byte) '\n';

   public static final byte CR = (byte) '\r';

   public static final byte SPACE = (byte) ' ';

   public static final byte TAB = (byte) '\t';

   /**
    * bytes read from the wire accumulate here for parsing
    */
   public byte[] accumulationBuffer = new byte[1024];

   /**
    * the number of bytes read from accumulationBuffer and parsed; always &lt;= writerIndex
    */
   public int readerIndex;

   /**
    * the number of bytes written to the accumulationBuffer; always >= readerIndex and &lt;= accumulationBuffer.length
    */
   public int writerIndex;

   public String command;

   public Map<String, String> headers;

   private int headerStartIndex;

   public boolean readingHeaders;

   public boolean headerValueWhitespace;

   public boolean inHeaderName;

   public String headerName;

   public boolean whiteSpaceOnly;

   public int contentLength;

   public String contentType;

   public int bodyStartIndex;

   //max len of EOL (default is 1 for '\n')
   protected int eolLen = 1;

   protected final VersionedStompFrameHandler handler;

   public StompDecoder(VersionedStompFrameHandler handler) {
      this.handler = handler;
   }

   protected int getMaxFrameSize() {
      return handler.connection.getMaxFrameSize();
   }

   protected int getCurrentMaxFrameSize() {
      StompConnection conn = handler.connection;
      return conn.isConnectProcessed() ? conn.getMaxFrameSize() : conn.getInitialMaxFrameSize();
   }

   public boolean hasBytes() {
      return writerIndex > readerIndex;
   }

   /**
    * Stomp format is a command on the first line followed by a set of headers NAME:VALUE followed by an empty line
    * followed by an optional message body terminated with a null character.
    * <p>
    * Note: This is the decoder for 1.0 stomp frames. However to support for stomp 1.1 and 1.2, it is also responsible
    * for giving out a proper exception when it detects unsupported EOLs ("\r\n" valid for 1.2 only). The
    * StompConnection will switch to proper version decoders on catching such exceptions.
    * <p>
    * Algorithm:
    * <ul>
    * <li>Bytes from the wire accumulate in {@link accumulationBuffer}; tracked by {@link writerIndex}
    * <li>Parsing happens incrementally across three phases: command, headers, &amp; body
    * <li>Parsing progress is tracked by {@link readerIndex}
    * <li>Returns {@code null} for "need more bytes" or a {@link StompFrame} when the current frame is complete
    * <li>Pipelined frames (multiple frames in one read) remain accumulated until their turn to be parsed
    * <li>When parsing for a frame completes {@link accumulationBuffer} is compacted:
    * <ul>
    *    <li>resets {@link readerIndex} to 0
    *    <li>reduces {@link writerIndex} by the number of bytes in the completed frame; {@link writerIndex} therefore
    *    becomes the count of leftover bytes for the next frame(s)
    * </ul>
    * <li>Frame size is enforced by comparing {@link readerIndex} against the max every time it increases. See
    * {@link #incrementReaderIndex()} and {@link #incrementReaderIndex(int)}
    * </ul>
    *
    * @param buffer bytes coming off the wire to accumulate and parse; can contain bytes for multiple complete frames or
    *               just one incomplete frame
    * @return a complete {@link StompFrame} when one is ready, or {@code null} if more bytes are needed to complete a
    * frame
    * @throws ActiveMQStompException if a frame exceeds the size limit or contains invalid syntax
    */
   public synchronized StompFrame decode(final ActiveMQBuffer buffer) throws ActiveMQStompException {
      int bytesToRead = buffer.readableBytes();
      int requiredCapacity = Math.addExact(writerIndex, bytesToRead);
      if (requiredCapacity > accumulationBuffer.length) {
         resizeAccumulationBuffer(requiredCapacity, bytesToRead);
      }

      buffer.readBytes(accumulationBuffer, writerIndex, bytesToRead);
      writerIndex = Math.addExact(writerIndex, bytesToRead);

      if (command == null) {
         if (!parseCommand()) {
            return null;
         }
      }

      if (readingHeaders) {
         if (!parseHeaders()) {
            return null;
         }
      }

      // Now the body
      StompFrame ret = parseBody();

      return ret;
   }

   private void rejectIfTooLarge(int size) throws ActiveMQStompException {
      int currentMax = getCurrentMaxFrameSize();
      if (size > currentMax) {
         ActiveMQStompException error = BUNDLE.frameTooLarge(currentMax).setHandler(handler);
         error.setCode(ActiveMQStompException.FRAME_TOO_LARGE);
         throw error;
      }
   }

   /**
    * This calls {@link #incrementReaderIndex(int)} with {@code 1} as the parameter.
    * <p>
    * The return value allows using this method in place of {@code readerIndex++}.
    *
    * @see #incrementReaderIndex(int)
    */
   protected int incrementReaderIndex() throws ActiveMQStompException {
      return incrementReaderIndex(1);
   }

   /**
    * Adds the delta to the {@link readerIndex} and checks to see if it's too large.
    *
    * @param delta the amount to increase the {@link readerIndex}
    * @return the value of {@link readerIndex} <b>before</b> the delta is added
    * @throws ActiveMQStompException if the value of {@link readerIndex} is too large after the delta is added
    */
   protected int incrementReaderIndex(int delta) throws ActiveMQStompException {
      checkDelta(delta);
      int returnValue = readerIndex;
      readerIndex = Math.addExact(readerIndex, delta);
      rejectIfTooLarge(readerIndex);
      return returnValue;
   }

   private void checkDelta(int delta) {
      if (delta < 0) {
         throw BUNDLE.deltaIsNegative(delta);
      }
   }

   protected StompFrame parseBody() throws ActiveMQStompException {
      byte[] content = null;

      if (contentLength != -1) {
         // use long arithmetic to prevent overflow
         if ((long) readerIndex + contentLength + 1 > writerIndex) {
            // Need more bytes
         } else {
            content = new byte[contentLength];

            System.arraycopy(accumulationBuffer, readerIndex, content, 0, contentLength);

            incrementReaderIndex(contentLength);

            consumeBodyTerminator();
         }
      } else {
         // Need to scan for terminating NUL

         if (bodyStartIndex == -1) {
            bodyStartIndex = readerIndex;
         }

         while (readerIndex < writerIndex) {
            if (accumulationBuffer[incrementReaderIndex()] == 0) {
               content = new byte[readerIndex - bodyStartIndex - 1];

               System.arraycopy(accumulationBuffer, bodyStartIndex, content, 0, content.length);

               break;
            }
         }
      }

      if (content != null) {
         compactAccumulationBuffer();

         StompFrame frame = handler.createStompFrame(command, headers, content);

         // reset for parsing next frame
         init();
         return frame;
      } else {
         return null;
      }
   }

   /**
    * Steps over the NUL that terminates a frame whose body was delimited by a content-length header. The byte
    * following the body is required to be that terminator, so it is simply skipped.
    */
   protected void consumeBodyTerminator() throws ActiveMQStompException {
      incrementReaderIndex();
   }

   protected void compactAccumulationBuffer() throws ActiveMQStompException {
      if (writerIndex > readerIndex) {
         if (accumulationBuffer[readerIndex] == NEW_LINE) {
            incrementReaderIndex();
         }

         if (writerIndex > readerIndex) {
            // there's more data still in the buffer that must be parsed
            System.arraycopy(accumulationBuffer, readerIndex, accumulationBuffer, 0, writerIndex - readerIndex);
         }
      }

      writerIndex = writerIndex - readerIndex;
      readerIndex = 0;
   }

   protected boolean parseHeaders() throws ActiveMQStompException {
      if (headerStartIndex == -1) {
         headerStartIndex = readerIndex;
      }

      // Now the headers
   outer:
      while (true) {
         byte b = accumulationBuffer[incrementReaderIndex()];

         switch (b) {
            case HEADER_SEPARATOR: {
               if (inHeaderName) {
                  headerName = new String(accumulationBuffer, headerStartIndex, readerIndex - headerStartIndex - 1);

                  inHeaderName = false;

                  headerStartIndex = readerIndex;

                  headerValueWhitespace = true;
               }

               whiteSpaceOnly = false;

               break;
            }
            case NEW_LINE: {
               if (whiteSpaceOnly) {
                  // Headers are terminated by a blank line
                  readingHeaders = false;

                  break outer;
               }

               String headerValue = new String(accumulationBuffer, headerStartIndex, readerIndex - headerStartIndex - 1);

               headers.put(headerName, headerValue);

               handleContentLength(headerName, headerValue);

               whiteSpaceOnly = true;

               headerStartIndex = readerIndex;

               inHeaderName = true;

               headerValueWhitespace = false;

               break;
            }
            case SPACE: {
            }
            case TAB: {
               if (TRIM_LEADING_HEADER_VALUE_WHITESPACE && headerValueWhitespace) {
                  // trim off leading whitespace from header values.
                  // The STOMP spec examples seem to imply that whitespace should be trimmed although it is not
                  // explicit in the spec
                  // Apache Artemis + StompConnect also seems to trim whitespace from header values.
                  // Trimming is problematic though if the user has set a header with a value which deliberately
                  // has leading whitespace since this will be removed.
                  headerStartIndex++;
               }

               break;
            }
            default: {
               whiteSpaceOnly = false;

               headerValueWhitespace = false;
            }
         }
         if (readerIndex == writerIndex) {
            // Run out of data

            return false;
         }
      }
      return true;
   }

   protected void handleContentLength(String headerName, String headerValue) throws ActiveMQStompException {
      if (Stomp.Headers.CONTENT_LENGTH.equals(headerName)) {
         int declaredLength;
         try {
            declaredLength = Integer.parseInt(headerValue);
         } catch (NumberFormatException e) {
            declaredLength = -1;
         }
         if (declaredLength < 0) {
            ActiveMQStompException error = BUNDLE.invalidContentLength(headerValue).setHandler(handler);
            error.setCode(ActiveMQStompException.INVALID_CONTENT_LENGTH);
            throw error;
         }
         rejectIfTooLarge(Math.addExact(readerIndex, declaredLength));
         contentLength = declaredLength;
      }
   }

   /**
    * Drops EOLs that sit in front of the next command. They are legal between frames (1.1+ clients send them as
    * heart-beats) and belong to no frame, so they must be discarded as they are consumed rather than left to be
    * rescanned on every subsequent read and to count against the frame size limit.
    */
   protected void discardConsumedEOLs(int count) {
      if (count > 0) {
         System.arraycopy(accumulationBuffer, count, accumulationBuffer, 0, writerIndex - count);
         writerIndex -= count;
      }
   }

   protected boolean parseCommand() throws ActiveMQStompException {
      int offset = 0;
      boolean nextChar = false;

      // Some badly behaved STOMP clients add a \n *after* the terminating NUL char at the end of the
      // STOMP frame this can manifest as an extra \n at the beginning when the
      // next STOMP frame is read - we need to deal with this.
      // Besides, Stomp 1.2 allows for extra EOLs after NULL (i.e.
      // either "[\r]\n"s or "\n"s)
      while (offset < writerIndex) {
         if (accumulationBuffer[offset] == NEW_LINE) {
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
      }

      if (nextChar) {
         throw BUNDLE.badCRs().setHandler(handler);
      }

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
            if (accumulationBuffer[offset + 1] == B) {
               if (!tryIncrementReaderIndex(offset + COMMAND_ABORT_LENGTH + 1)) {
                  return false;
               }

               // ABORT
               command = COMMAND_ABORT;
            } else {
               if (!tryIncrementReaderIndex(offset + COMMAND_ACK_LENGTH + 1)) {
                  return false;
               }

               // ACK
               command = COMMAND_ACK;
            }
            break;
         }
         case B: {
            if (!tryIncrementReaderIndex(offset + COMMAND_BEGIN_LENGTH + 1)) {
               return false;
            }

            // BEGIN
            command = COMMAND_BEGIN;

            break;
         }
         case C: {
            if (accumulationBuffer[offset + 2] == M) {
               if (!tryIncrementReaderIndex(offset + COMMAND_COMMIT_LENGTH + 1)) {
                  return false;
               }

               // COMMIT
               command = COMMAND_COMMIT;
            } else if (accumulationBuffer[offset + 7] == E) {
               if (!tryIncrementReaderIndex(offset + COMMAND_CONNECTED_LENGTH + 1)) {
                  return false;
               }

               // CONNECTED
               command = COMMAND_CONNECTED;
            } else {
               if (!tryIncrementReaderIndex(offset + COMMAND_CONNECT_LENGTH + 1)) {
                  return false;
               }

               // CONNECT
               command = COMMAND_CONNECT;
            }
            break;
         }
         case D: {
            if (!tryIncrementReaderIndex(offset + COMMAND_DISCONNECT_LENGTH + 1)) {
               return false;
            }

            // DISCONNECT
            command = COMMAND_DISCONNECT;

            break;
         }
         case R: {
            if (!tryIncrementReaderIndex(offset + COMMAND_RECEIPT_LENGTH + 1)) {
               return false;
            }

            // RECEIPT
            command = COMMAND_RECEIPT;

            break;
         }
         case E: {
            if (!tryIncrementReaderIndex(offset + COMMAND_ERROR_LENGTH + 1)) {
               return false;
            }

            // ERROR
            command = COMMAND_ERROR;

            break;
         }
         case M: {
            if (!tryIncrementReaderIndex(offset + COMMAND_MESSAGE_LENGTH + 1)) {
               return false;
            }

            // MESSAGE
            command = COMMAND_MESSAGE;

            break;
         }
         case S: {
            if (accumulationBuffer[offset + 1] == E) {
               if (!tryIncrementReaderIndex(offset + COMMAND_SEND_LENGTH + 1)) {
                  return false;
               }

               // SEND
               command = COMMAND_SEND;
            } else if (accumulationBuffer[offset + 1] == T) {
               if (!tryIncrementReaderIndex(offset + COMMAND_STOMP_LENGTH + 1)) {
                  return false;
               }

               // STOMP
               command = COMMAND_STOMP;
            } else {
               if (!tryIncrementReaderIndex(offset + COMMAND_SUBSCRIBE_LENGTH + 1)) {
                  return false;
               }

               // SUBSCRIBE
               command = COMMAND_SUBSCRIBE;
            }
            break;
         }
         case U: {
            if (!tryIncrementReaderIndex(offset + COMMAND_UNSUBSCRIBE_LENGTH + 1)) {
               return false;
            }

            // UNSUBSCRIBE
            command = COMMAND_UNSUBSCRIBE;

            break;
         }
         default: {
            throwInvalid();
         }
      }

      // Sanity check
      byte expectedNewLine = accumulationBuffer[readerIndex - 1];
      if (expectedNewLine != NEW_LINE) {
         //give a signal to try other versions
         ActiveMQStompException error = BUNDLE.notValidNewLine(expectedNewLine).setHandler(handler);
         error.setCode(ActiveMQStompException.INVALID_EOL_V10);
         error.setBody(BUNDLE.unexpectedNewLine(expectedNewLine));
         throw error;
      }

      return true;
   }

   public void throwInvalid() throws ActiveMQStompException {
      String byteArrayDump = this.dumpByteArray(accumulationBuffer);
      ActiveMQStompException error = BUNDLE.invalidCommand(byteArrayDump).setHandler(handler);
      error.setCode(ActiveMQStompException.INVALID_COMMAND);
      error.setBody(BUNDLE.invalidFrame(byteArrayDump));
      throw error;
   }

   public void init() {
      readerIndex = 0;

      command = null;

      headers = new HashMap<>();

      this.headerStartIndex = -1;

      readingHeaders = true;

      inHeaderName = true;

      headerValueWhitespace = false;

      headerName = null;

      whiteSpaceOnly = true;

      contentLength = -1;

      contentType = null;

      bodyStartIndex = -1;
   }

   private void resizeAccumulationBuffer(int requiredCapacity, int bytesToRead) {
      int maxCapacity = Math.max(requiredCapacity, Math.addExact(getCurrentMaxFrameSize(), bytesToRead));
      byte[] oldBuffer = accumulationBuffer;
      accumulationBuffer = new byte[ByteBufAllocator.DEFAULT.calculateNewCapacity(requiredCapacity, maxCapacity)];
      System.arraycopy(oldBuffer, 0, accumulationBuffer, 0, oldBuffer.length);
   }

   protected boolean tryIncrementReaderIndex(final int delta) throws ActiveMQStompException {
      checkDelta(delta);
      if (Math.addExact(readerIndex, delta) >= writerIndex) {
         return false;
      } else {
         incrementReaderIndex(delta);
         return true;
      }
   }

   private String dumpByteArray(final byte[] bytes) {
      StringBuilder str = new StringBuilder();

      for (int i = 0; i < writerIndex; i++) {
         char b = (char) bytes[i];

         if (b < 33 || b > 136) {
            //Unreadable characters

            str.append(bytes[i]);
         } else {
            str.append(b);
         }

         if (i != bytes.length - 1) {
            str.append(",");
         }
      }

      return str.toString();
   }

   /**
    * This should be overridden by subclasses.
    */
   public void init(StompDecoder decoder) {
   }
}
