/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.activemq.artemis.core.protocol.mqtt;

import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.core.server.MessageReference;
import org.apache.activemq.artemis.logs.BundleFactory;
import org.apache.activemq.artemis.logs.annotation.LogBundle;
import org.apache.activemq.artemis.logs.annotation.LogMessage;

/**
 * Logger Codes 830000 - 839999
 */
@LogBundle(projectCode = "AMQ", regexID = "83[0-9]{4}", retiredIDs = {834015})
public interface MQTTLogger {

   MQTTLogger LOGGER = BundleFactory.newBundle(MQTTLogger.class, MQTTLogger.class.getPackage().getName());

   @LogMessage(id = 832000, value = "Unable to send message to MQTT client {}: {}", level = LogMessage.Level.WARN)
   void unableToSendMessage(String clientId, MessageReference message, Exception e);

   @LogMessage(id = 832001, value = "MQTT client {} failed to acknowledge message: {}", level = LogMessage.Level.WARN)
   void failedToAckMessage(String clientId, String exceptionMessage);

   @LogMessage(id = 834000, value = "Error removing subscription.", level = LogMessage.Level.ERROR)
   void errorRemovingSubscription(Exception e);

   @LogMessage(id = 834001, value = "Error disconnecting client.", level = LogMessage.Level.ERROR)
   void errorDisconnectingClient(Exception e);

   @LogMessage(id = 834002, value = "Error processing MQTT packet; client ID: {}; packet: {}; {}", level = LogMessage.Level.ERROR)
   void errorProcessingPacket(String clientId, String packet, String exceptionMessage, Exception e);

   @LogMessage(id = 834003, value = "Error sending will message.", level = LogMessage.Level.ERROR)
   void errorSendingWillMessage(Exception e);

   @LogMessage(id = 834004, value = "Error disconnecting consumer.", level = LogMessage.Level.ERROR)
   void errorDisconnectingConsumer(Exception e);

   @LogMessage(id = 834005, value = "Failed to cast property {}.", level = LogMessage.Level.ERROR)
   void failedToCastProperty(String property);

   @LogMessage(id = 834006, value = "Failed to publish MQTT message. Client ID: {}. Packet ID: {}. Exception message: {}", level = LogMessage.Level.ERROR)
   void failedToPublishMqttMessage(String clientId, int packetId, String exceptionMessage, Throwable t);

   @LogMessage(id = 834007, value = "Authorization failure sending will message: {}", level = LogMessage.Level.ERROR)
   void authorizationFailureSendingWillMessage(String message);

   @LogMessage(id = 834008, value = "Failed to remove session state for client with ID: {}", level = LogMessage.Level.ERROR)
   void failedToRemoveSessionState(String clientID, Exception e);

   @LogMessage(id = 834009, value = "Ignoring duplicate MQTT QoS2 PUBLISH (DUP flag not set); packet ID: {}; client ID: {}. Unexpected reuse of an in-flight packet ID.", level = LogMessage.Level.WARN)
   void ignoringUnexpectedDuplicatePacketId(long packetId, String clientId);

   @LogMessage(id = 834010, value = "Unable to scan MQTT sessions", level = LogMessage.Level.ERROR)
   void unableToScanSessions(Exception e);

   @LogMessage(id = 834011, value = "Invalid MQTT session state message. Type is incorrect: {}. Will not load this state into memory.", level = LogMessage.Level.WARN)
   void sessionStateMessageIncorrectType(String type);

   @LogMessage(id = 834012, value = "Invalid MQTT session state message. Client ID is empty or null. Will not load this state into memory.", level = LogMessage.Level.WARN)
   void sessionStateMessageBadClientId();

   @LogMessage(id = 834013, value = "Invalid MQTT session state message. Will not load this state into memory.", level = LogMessage.Level.WARN)
   void errorDeserializingStateMessage(Exception e);

   @LogMessage(id = 834014, value = "MQTT client {} sent PUBREC for packet {}, but acknowledgement failed. Internal consumer {} not found.", level = LogMessage.Level.WARN)
   void failedToAckMessageConsumerNotFound(String clientId, int packetId, long consumerId);

   @LogMessage(id = 834016, value = "Storage operation failed. Error code: {}; message: {}", level = LogMessage.Level.ERROR)
   void storageOperationError(int errorCode, String errorMessage);

   @LogMessage(id = 834017, value = "Ignoring duplicate MQTT QoS2 PUBLISH (DUP flag set); packet ID: {}; client ID: {}. Expected reuse of an in-flight packet ID.", level = LogMessage.Level.INFO)
   void ignoringExpectedDuplicatePacketId(long packetId, String clientId);

   @LogMessage(id = 834018, value = "Skipping MQTT user property {} on message {} for client {} because its position is not an integer.", level = LogMessage.Level.WARN)
   void userPropertyPositionNotInteger(SimpleString propertyName, long messageId, String clientId);

   @LogMessage(id = 834019, value = "Skipping MQTT user property {} on message {} for client {} because its position ({}) is negative.", level = LogMessage.Level.WARN)
   void userPropertyPositionNegative(SimpleString propertyName, long messageId, String clientId, int position);

   @LogMessage(id = 834020, value = "Skipping MQTT user property {} on message {} for client {} because it has no key.", level = LogMessage.Level.WARN)
   void userPropertyMissingKey(SimpleString propertyName, long messageId, String clientId);

   @LogMessage(id = 834021, value = "Skipping MQTT user property {} on message {} for client {} because its value is not a string.", level = LogMessage.Level.WARN)
   void userPropertyValueNotString(SimpleString propertyName, long messageId, String clientId);

   @LogMessage(id = 834022, value = "MQTT user property {} on message {} for client {} replaced the user property with key {} previously found at position {}.", level = LogMessage.Level.WARN)
   void userPropertyPositionDuplicated(SimpleString propertyName, long messageId, String clientId, String replacedKey, int position);

   @LogMessage(id = 834023, value = "Found {} MQTT user properties on message {} for client {}, but {} is {}.", level = LogMessage.Level.WARN)
   void userPropertyCountMismatch(int foundCount, long messageId, String clientId, String countPropertyName, Integer countPropertyValue);

   @LogMessage(id = 834024, value = "Found {} MQTT user properties on message {} for client {}, but {} is {}; discarding the surplus from the end.", level = LogMessage.Level.WARN)
   void userPropertyCountExceeded(int foundCount, long messageId, String clientId, String countPropertyName, int countPropertyValue);

   @LogMessage(id = 834025, value = "Discarding all MQTT user properties on message {} for client {} because {} is absent or not an integer.", level = LogMessage.Level.WARN)
   void userPropertyCountNotInteger(long messageId, String clientId, String countPropertyName);

   @LogMessage(id = 834026, value = "Discarding all MQTT user properties on message {} for client {} because {} is negative ({}).", level = LogMessage.Level.WARN)
   void userPropertyCountNegative(long messageId, String clientId, String countPropertyName, int countPropertyValue);
}
