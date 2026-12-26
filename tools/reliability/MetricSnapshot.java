import com.sun.tools.attach.VirtualMachine;
import javax.management.ObjectName;
import javax.management.remote.JMXConnectorFactory;
import javax.management.remote.JMXServiceURL;

// Invoked only with the PID of a Java process launched by this verification harness.
public final class MetricSnapshot {
    public static void main(String[] args) throws Exception {
        if (args.length < 3 || !args[0].matches("[1-9][0-9]*")) throw new IllegalArgumentException("Use the disposable harness");
        var vm = VirtualMachine.attach(args[0]);
        String address;
        try {
            if (!java.util.UUID.fromString(args[1]).toString().equals(vm.getSystemProperties().getProperty("opspilot.reliability.run-id"))) {
                throw new IllegalArgumentException("JVM belongs to another run");
            }
            address = vm.startLocalManagementAgent();
        } finally {
            vm.detach();
        }
        try (var connection = JMXConnectorFactory.connect(new JMXServiceURL(address))) {
            var server = connection.getMBeanServerConnection();
            var endpoint = new ObjectName("org.springframework.boot:type=Endpoint,name=Metrics");
            var operation = java.util.Arrays.stream(server.getMBeanInfo(endpoint).getOperations())
                    .filter(method -> method.getName().equals("metric")).findFirst().orElseThrow();
            var signature = java.util.Arrays.stream(operation.getSignature())
                    .map(parameter -> parameter.getType()).toArray(String[]::new);
            for (int index = 2; index < args.length; index++) {
                var parameters = new Object[signature.length];
                parameters[0] = args[index];
                try {
                    var result = server.invoke(endpoint, operation.getName(), parameters, signature);
                    System.out.println(args[index] + "=" + (result == null ? "unavailable" : result));
                } catch (javax.management.MBeanException unavailable) {
                    System.out.println(args[index] + "=unavailable");
                }
            }
        }
    }
}
