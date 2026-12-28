/*
 * This file is part of messenger-java, a Java port of the Symfony Messenger component.
 *
 * (c) Fabien Potencier <fabien@symfony.com> and the Symfony contributors (original PHP code)
 * (c) Mateusz Bochen (Java port)
 *
 * For the full copyright and license information, please view the LICENSE
 * file that was distributed with this source code.
 */
package io.github.mateuszbochen.messenger.worker;

import java.util.List;

/**
 * Tells what a worker consumes.
 *
 * @param transportNames the names of the transports, in order of priority
 * @param queueNames     the queues the worker is limited to, empty when it consumes all queues
 */
public record WorkerMetadata(List<String> transportNames, List<String> queueNames) {
}
