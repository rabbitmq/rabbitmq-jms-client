// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at https://mozilla.org/MPL/2.0/.
//
// Copyright (c) 2013-2024 Broadcom. All Rights Reserved. The term "Broadcom" refers to Broadcom Inc. and/or its subsidiaries.
package com.rabbitmq.integration.tests;

import com.rabbitmq.jms.util.Shell;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.jms.*;

import java.io.IOException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Integration test
 */
public class SelectedTopicMessageIT extends AbstractITTopic {
    private static final String TOPIC_NAME = "test.topic." + SelectedTopicMessageIT.class.getCanonicalName();

    @Test
    public void testSendAndReceiveTextMessages() throws Exception {
        topicConn.start();
        TopicSession topicSession = topicConn.createTopicSession(false, Session.DUPS_OK_ACKNOWLEDGE);
        Topic topic = topicSession.createTopic(TOPIC_NAME);
        TopicPublisher sender = topicSession.createPublisher(topic);
        TestConfiguration[] configurations = new TestConfiguration[]{
                new TestConfiguration(
                        topicSession.createSubscriber(topic, "boolProp", false),
                        "boolean property set to false",
                        message -> message.setBooleanProperty("boolProp", true)
                ),
                new TestConfiguration(
                        topicSession.createSubscriber(topic, "not boolProp", false),
                        "boolean property set to true",
                        message -> message.setBooleanProperty("boolProp", false)
                ),
                new TestConfiguration(
                        topicSession.createSubscriber(topic, "someField LIKE 'some%'", false),
                        "string property matching a like operator starting with 'some'",
                        message -> message.setStringProperty("someField", "some")
                ),
                new TestConfiguration(
                        topicSession.createSubscriber(topic, "someField LIKE 'test%'", false),
                        "string property matching a like operator starting with 'test'",
                        message -> message.setStringProperty("someField", "test")
                )
        };

        sender.setDeliveryMode(DeliveryMode.NON_PERSISTENT);

        for (TestConfiguration configuration : configurations) {
            TextMessage message = topicSession.createTextMessage(configuration.message);
            configuration.messageConfigurator.configure(message);
            sender.send(message);
        }

        for (TestConfiguration configuration : configurations) {
            TextMessage message = (TextMessage) configuration.subscriber.receive(1000);
            assertEquals(configuration.message, message.getText());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void selectorsDoNotRouteMessagesBetweenDifferentTopics(boolean durable) throws Exception {
        topicConn.start();
        TopicSession session = topicConn.createTopicSession(false, Session.AUTO_ACKNOWLEDGE);
        String suffix = UUID.randomUUID().toString();
        Topic topicA = session.createTopic(TOPIC_NAME + ".a." + suffix);
        Topic topicB = session.createTopic(TOPIC_NAME + ".b." + suffix);
        String nameA = "subscriber-a-" + suffix;
        String nameB = "subscriber-b-" + suffix;
        try (TopicSubscriber subscriberA = durable
            ? session.createDurableSubscriber(topicA, nameA, "color = 'blue'", false)
            : session.createSubscriber(topicA, "color = 'blue'", false);
             TopicSubscriber subscriberB = durable
                 ? session.createDurableSubscriber(topicB, nameB, "color = 'red'", false)
                 : session.createSubscriber(topicB, "color = 'red'", false);
             TopicPublisher publisherA = session.createPublisher(topicA);
             TopicPublisher publisherB = session.createPublisher(topicB)) {
            TextMessage redA = session.createTextMessage("red on A");
            redA.setStringProperty("color", "red");
            publisherA.send(redA);

            TextMessage blueB = session.createTextMessage("blue on B");
            blueB.setStringProperty("color", "blue");
            publisherB.send(blueB);

            TextMessage blueA = session.createTextMessage("blue on A");
            blueA.setStringProperty("color", "blue");
            publisherA.send(blueA);

            TextMessage redB = session.createTextMessage("red on B");
            redB.setStringProperty("color", "red");
            publisherB.send(redB);

            TextMessage receivedA = (TextMessage) subscriberA.receive(2000);
            TextMessage receivedB = (TextMessage) subscriberB.receive(2000);
            assertThat(receivedA).isNotNull();
            assertThat(receivedB).isNotNull();
            assertEquals("blue on A", receivedA.getText());
            assertEquals("red on B", receivedB.getText());
            assertThat(subscriberA.receive(250)).isNull();
            assertThat(subscriberB.receive(250)).isNull();
        } finally {
            if (durable) {
                session.unsubscribe(nameA);
                session.unsubscribe(nameB);
            }
            session.close();
        }
    }

    @Test
    public void durableTopicSubscriberWithSelectorCreatesExchangesBetweenRestarts() throws Exception {
        String topicName = TOPIC_NAME + UUID.randomUUID().toString().substring(0, 10);
        long exchangeInitialCount = exchangeCount();
        String subscriberName = UUID.randomUUID().toString();
        topicConn.start();
        TopicSession topicSession = topicConn.createTopicSession(false, Session.DUPS_OK_ACKNOWLEDGE);
        Topic topic = topicSession.createTopic(topicName);
        TopicSubscriber receiver = topicSession.createDurableSubscriber(
            topic, subscriberName, "boolProp", false);
        TopicPublisher sender = topicSession.createPublisher(topic);
        sender.setDeliveryMode(DeliveryMode.NON_PERSISTENT);
        TextMessage message = topicSession.createTextMessage("hello true");
        message.setBooleanProperty("boolProp", true);
        sender.send(message);

        assertThat(receiver.receive(1000)).isNotNull();
        assertThat(exchangeCount()).isEqualTo(exchangeInitialCount + 1);

        sender.close();
        receiver.close();

        reconnect();

        topicConn.start();
        topicSession = topicConn.createTopicSession(false, Session.DUPS_OK_ACKNOWLEDGE);
        topic = topicSession.createTopic(topicName);
        receiver = topicSession.createDurableSubscriber(
            topic, subscriberName, "boolProp", false);
        sender = topicSession.createPublisher(topic);
        sender.setDeliveryMode(DeliveryMode.NON_PERSISTENT);
        message = topicSession.createTextMessage("hello true");
        message.setBooleanProperty("boolProp", true);
        sender.send(message);

        assertThat(receiver.receive(1000)).isNotNull();

        assertThat(exchangeCount()).isEqualTo(exchangeInitialCount + 2);

        topicSession.unsubscribe(subscriberName);
        assertThat(exchangeCount()).isEqualTo(exchangeInitialCount);
    }

    private static long exchangeCount() throws IOException {
        return Shell.listExchanges().stream()
            // the JMS durable topic may be created for the test,
            // counting it makes expectation calculation more complicated,
            // so we filter it out
            .filter(e -> !"jms.durable.topic".equals(e.name()))
            .count();
    }

    @FunctionalInterface
    private interface MessageConfigurator {

        void configure(Message message) throws Exception;

    }

    private static class TestConfiguration {

        TopicSubscriber subscriber;
        String message;
        MessageConfigurator messageConfigurator;

        public TestConfiguration(TopicSubscriber subscriber, String message, MessageConfigurator messageConfigurator) {
            this.subscriber = subscriber;
            this.message = message;
            this.messageConfigurator = messageConfigurator;
        }
    }
}
