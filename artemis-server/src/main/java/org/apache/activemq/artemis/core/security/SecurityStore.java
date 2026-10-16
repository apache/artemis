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
package org.apache.activemq.artemis.core.security;

import javax.security.auth.Subject;

import org.apache.activemq.artemis.api.core.ActiveMQSecurityException;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.spi.core.protocol.RemotingConnection;

public interface SecurityStore {

   /**
    * @param validatedUser the name of user which was validated
    * @param isClusterUser whether this user is the administratively defined "cluster user"
    */
   record AuthenticationResult(String validatedUser, boolean isClusterUser) {}

   /**
    * Equivalent to {@link #authenticate(String, String, RemotingConnection, String)} with {@code securityDomain} set to
    * {@code null}.
    *
    * @see #authenticate(String, String, RemotingConnection, String)
    */
   AuthenticationResult authenticate(String user, String password, RemotingConnection remotingConnection) throws Exception;

   /**
    * Authenticates a user with their credentials.
    *
    * @param user               the username to authenticate; may be null
    * @param password           the password to validate; may be null
    * @param remotingConnection the connection making the authentication request; may be null
    * @param securityDomain     the security domain to use for authentication; may be null
    * @return the {@link AuthenticationResult}, or {@code null} if security is disabled
    * @throws ActiveMQSecurityException if authentication fails (wrong credentials, failed validation)
    * @throws Exception                 if other errors occur during authentication
    */
   AuthenticationResult authenticate(String user, String password, RemotingConnection remotingConnection, String securityDomain) throws ActiveMQSecurityException, Exception;

   void check(SimpleString address, CheckType checkType, SecurityAuth session) throws Exception;

   void check(SimpleString address, SimpleString queue, CheckType checkType, SecurityAuth session) throws Exception;

   boolean hasPermission(SimpleString address, SimpleString queue, CheckType checkType, SecurityAuth session) throws Exception;

   boolean isSecurityEnabled();

   void setSecurityEnabled(boolean securityEnabled);

   void stop();

   Subject getSessionSubject(SecurityAuth session);

   long getAuthenticationSuccessCount();

   long getAuthenticationFailureCount();

   long getAuthorizationSuccessCount();

   long getAuthorizationFailureCount();
}
